package com.taef.core.engine;

import com.taef.core.model.Evidence;
import com.taef.core.model.FusionResult;
import com.taef.core.model.ReportedState;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Deterministic implementation of the Trust-Adaptive Evidence Fusion (TAEF) Engine.
 *
 * <p>Formula for each state:
 * <pre>
 *   RawScore(state) = [ &Sigma; reliability(source) &times; exp(-&lambda; &times; &Delta;t) ] &times; [ 1 + &beta; &times; ln(1 + k) ]
 *   Confidence(state) = RawScore(state) / &Sigma; RawScore(all_states)
 * </pre>
 *
 * <p>Where:
 * <ul>
 *   <li>{@code &Delta;t} = age in seconds from evidence timestamp to reference time (clamped to &ge; 0).</li>
 *   <li>{@code k} = number of unique, independent evidence sources corroborating the state.</li>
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

        // Group evidence by ReportedState, deduplicating multiple records from the same source.
        // For a given source reporting the same state, we retain the most recent evidence.
        Map<ReportedState, Map<String, Evidence>> sourcesByState = new EnumMap<>(ReportedState.class);
        for (ReportedState state : ReportedState.values()) {
            sourcesByState.put(state, new HashMap<>());
        }

        int validCount = 0;
        for (Evidence evidence : evidenceList) {
            if (evidence == null || evidence.getSourceId() == null || evidence.getReportedState() == null) {
                continue;
            }
            validCount++;
            ReportedState state = evidence.getReportedState();
            String sourceId = evidence.getSourceId();

            Map<String, Evidence> sourceMap = sourcesByState.get(state);
            Evidence existing = sourceMap.get(sourceId);
            if (existing == null || isMoreRecent(evidence, existing)) {
                sourceMap.put(sourceId, evidence);
            }
        }

        if (validCount == 0) {
            return new FusionResult(ReportedState.UNKNOWN, 0.0, normalizedScores);
        }

        Map<ReportedState, Double> rawScores = new EnumMap<>(ReportedState.class);
        double totalRawScore = 0.0;

        for (ReportedState state : ReportedState.values()) {
            Map<String, Evidence> uniqueSources = sourcesByState.get(state);
            int k = uniqueSources.size();

            if (k == 0) {
                rawScores.put(state, 0.0);
                continue;
            }

            double sumWeightedReliability = 0.0;
            for (Evidence evidence : uniqueSources.values()) {
                double reliability = Math.clamp(evidence.getSourceReliabilityAtCapture(), 0.0, 1.0);

                double deltaSeconds = 0.0;
                if (evidence.getTimestamp() != null && evidence.getTimestamp().isBefore(referenceTime)) {
                    deltaSeconds = Duration.between(evidence.getTimestamp(), referenceTime).toMillis() / 1000.0;
                }

                double decay = Math.exp(-config.lambda() * deltaSeconds);
                if (Double.isNaN(decay) || Double.isInfinite(decay)) {
                    decay = 0.0;
                }

                sumWeightedReliability += reliability * decay;
            }

            double corroborationBonus = 1.0 + config.beta() * Math.log(1.0 + k);
            double stateRawScore = sumWeightedReliability * corroborationBonus;

            if (Double.isNaN(stateRawScore) || Double.isInfinite(stateRawScore) || stateRawScore < 0.0) {
                stateRawScore = 0.0;
            }

            rawScores.put(state, stateRawScore);
            totalRawScore += stateRawScore;
        }

        if (totalRawScore <= 0.0 || Double.isNaN(totalRawScore) || Double.isInfinite(totalRawScore)) {
            return new FusionResult(ReportedState.UNKNOWN, 0.0, normalizedScores);
        }

        ReportedState winningState = ReportedState.UNKNOWN;
        double highestConfidence = -1.0;
        boolean isTie = false;

        for (ReportedState state : ReportedState.values()) {
            double normalized = rawScores.get(state) / totalRawScore;
            // Round-trip protection against -0.0 or precision artifacts
            normalized = Math.clamp(normalized, 0.0, 1.0);
            normalizedScores.put(state, normalized);

            if (normalized > highestConfidence) {
                highestConfidence = normalized;
                winningState = state;
                isTie = false;
            } else if (Double.compare(normalized, highestConfidence) == 0 && highestConfidence > 0.0) {
                isTie = true;
            }
        }

        if (isTie) {
            winningState = ReportedState.UNKNOWN;
        }

        return new FusionResult(winningState, highestConfidence, normalizedScores);
    }

    private boolean isMoreRecent(Evidence a, Evidence b) {
        if (a.getTimestamp() == null) return false;
        if (b.getTimestamp() == null) return true;
        return a.getTimestamp().isAfter(b.getTimestamp());
    }
}
