package com.taef.core.engine;

import com.taef.core.model.Evidence;
import com.taef.core.model.FusionResult;
import com.taef.core.model.ReportedState;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.TreeMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Deterministic implementation of the Trust-Adaptive Evidence Fusion (TAEF) Engine.
 *
 * <p>Formula for each state:
 * <pre>
 *   RawScore(state) = [ &Sigma; reliability(source) &times; exp(-&lambda; &times; &Delta;t) ] &times; [ 1 + &beta; &times; ln(1 + k) ]
 *   Share(state) = RawScore(state) / &Sigma; RawScore(all_states)
 *   Strength(state) = 1 - product(1 - decayed reliability) over supporting sources
 *   Confidence = min(winning share, winning strength)
 * </pre>
 *
 * <p>Where:
 * <ul>
 *   <li>{@code &Delta;t} = age in seconds from evidence timestamp to reference time (clamped to &ge; 0).</li>
 *   <li>{@code k} = number of distinct positive-weight sources corroborating the state.</li>
 *   <li>{@code &lambda;} = recency decay rate (per second).</li>
 *   <li>{@code &beta;} = corroboration scaling factor.</li>
 * </ul>
 */
public class TrustAdaptiveFusionEngine implements FusionEngine {

    private final FusionConfig config;

    public TrustAdaptiveFusionEngine() {
        this(FusionConfig.DEFAULT);
    }

    public TrustAdaptiveFusionEngine(FusionConfig config) {
        this.config = Objects.requireNonNull(config, "FusionConfig must not be null");
    }

    public FusionConfig getConfig() {
        return config;
    }

    @Override
    public FusionResult fuse(List<Evidence> evidenceList) {
        return fuse(evidenceList, Instant.now());
    }

    /**
     * Deterministically fuses evidence relative to a fixed reference time.
     *
     * @param evidenceList  the collection of evidence observations
     * @param referenceTime the reference point in time for age decay calculations
     * @return the fused result containing decided state, winning confidence, and normalized state scores
     */
    public FusionResult fuse(List<Evidence> evidenceList, Instant referenceTime) {
        Objects.requireNonNull(referenceTime, "referenceTime must not be null");

        Map<ReportedState, Double> normalizedScores = new EnumMap<>(ReportedState.class);
        for (ReportedState state : ReportedState.values()) {
            normalizedScores.put(state, 0.0);
        }

        if (evidenceList == null || evidenceList.isEmpty()) {
            return new FusionResult(ReportedState.UNKNOWN, 0.0, normalizedScores);
        }

        // One current observation per source across ALL states. Sort for reproducible sums.
        Map<String, Evidence> latest = new TreeMap<>();
        for (Evidence e : evidenceList) {
            if (e == null || e.getSourceId() == null || e.getSourceId().isBlank()
                    || e.getReportedState() == null || e.getTimestamp() == null) continue;
            latest.merge(e.getSourceId(), e, TrustAdaptiveFusionEngine::resolveLatest);
        }

        Map<ReportedState, Double> weights = new EnumMap<>(ReportedState.class);
        Map<ReportedState, Double> strengths = new EnumMap<>(ReportedState.class);
        Map<ReportedState, Integer> counts = new EnumMap<>(ReportedState.class);
        for (Evidence e : latest.values()) {
            double reliability = e.getSourceReliabilityAtCapture();
            if (!Double.isFinite(reliability) || reliability <= 0) continue;
            Duration age = Duration.between(e.getTimestamp(), referenceTime);
            double seconds = age.isNegative() ? 0 : age.getSeconds() + age.getNano() / 1e9;
            double weight = Math.min(1, reliability) * Math.exp(-config.lambda() * seconds);
            if (weight <= 0) continue;
            ReportedState state = e.getReportedState();
            counts.merge(state, 1, Integer::sum);
            weights.merge(state, weight, Double::sum);
            // Incremental complement product avoids cancellation for tiny weights.
            strengths.merge(state, weight, (strength, w) -> strength + (1 - strength) * w);
        }

        Map<ReportedState, Double> rawScores = new EnumMap<>(ReportedState.class);
        double totalRawScore = 0.0;
        for (ReportedState state : ReportedState.values()) {
            int k = counts.getOrDefault(state, 0);
            double stateRawScore = weights.getOrDefault(state, 0.0) * (1 + config.beta() * Math.log1p(k));
            rawScores.put(state, stateRawScore);
            totalRawScore += stateRawScore;
        }

        if (totalRawScore <= 0.0 || Double.isNaN(totalRawScore) || Double.isInfinite(totalRawScore)) {
            return new FusionResult(ReportedState.UNKNOWN, 0.0, normalizedScores);
        }

        ReportedState winningState = ReportedState.UNKNOWN;
        double highestShare = -1.0;
        boolean isTie = false;

        for (ReportedState state : ReportedState.values()) {
            double normalized = rawScores.get(state) / totalRawScore;
            // Round-trip protection against -0.0 or precision artifacts
            normalized = Math.clamp(normalized, 0.0, 1.0);
            normalizedScores.put(state, normalized);

            if (normalized > highestShare) {
                highestShare = normalized;
                winningState = state;
                isTie = false;
            } else if (Double.compare(normalized, highestShare) == 0 && highestShare > 0.0) {
                isTie = true;
            }
        }

        if (isTie) {
            double tiedConfidence = highestShare;
            for (ReportedState state : ReportedState.values()) {
                if (normalizedScores.get(state) == highestShare) {
                    tiedConfidence = Math.min(tiedConfidence, strengths.get(state));
                }
            }
            return new FusionResult(ReportedState.UNKNOWN, tiedConfidence, normalizedScores);
        }
        double confidence = Math.min(highestShare, strengths.get(winningState));
        return new FusionResult(winningState, confidence, normalizedScores);
    }

    private static Evidence resolveLatest(Evidence a, Evidence b) {
        int time = a.getTimestamp().compareTo(b.getTimestamp());
        if (time != 0) return time > 0 ? a : b;
        // A timestamp alone cannot order conflicting reports. Preserve uncertainty.
        double reliability = Math.min(a.getSourceReliabilityAtCapture(), b.getSourceReliabilityAtCapture());
        ReportedState state = a.getReportedState() == b.getReportedState()
                ? a.getReportedState() : ReportedState.UNKNOWN;
        return new Evidence(a.getSourceId(), a.getTransactionId(), state, a.getTimestamp(), reliability);
    }
}
