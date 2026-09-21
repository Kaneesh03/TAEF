package com.taef.core.engine;

import com.taef.core.model.FusionResult;
import com.taef.core.model.RecoveryDecision;
import com.taef.core.model.RecoveryDecisionType;
import com.taef.core.model.ReportedState;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.Objects;

/**
 * Standard threshold-based implementation of {@link RecoveryDecisionEngine}.
 *
 * <p>Operates in {@code O(1)} time complexity on the pre-computed {@link FusionResult}.
 * Evaluates the candidate state with the highest empirical confidence against
 * the configured high (&tau;<sub>high</sub>) and low (&tau;<sub>low</sub>) thresholds:
 *
 * <table border="1">
 *   <caption>Decision Matrix</caption>
 *   <tr><th>Candidate State</th><th>Confidence Condition</th><th>Decision</th><th>Requires More Evidence</th></tr>
 *   <tr><td>SUCCESS</td><td>confidence &ge; &tau;<sub>high</sub></td><td>VERIFY_SUCCESS</td><td>false</td></tr>
 *   <tr><td>SUCCESS</td><td>&tau;<sub>low</sub> &le; confidence &lt; &tau;<sub>high</sub></td><td>WAIT</td><td>true</td></tr>
 *   <tr><td>SUCCESS</td><td>confidence &lt; &tau;<sub>low</sub></td><td>MANUAL_ESCALATION</td><td>false</td></tr>
 *   <tr><td>FAILED</td><td>confidence &ge; &tau;<sub>high</sub></td><td>VERIFY_FAILURE</td><td>false</td></tr>
 *   <tr><td>FAILED</td><td>&tau;<sub>low</sub> &le; confidence &lt; &tau;<sub>high</sub></td><td>WAIT</td><td>true</td></tr>
 *   <tr><td>FAILED</td><td>confidence &lt; &tau;<sub>low</sub></td><td>MANUAL_ESCALATION</td><td>false</td></tr>
 *   <tr><td>UNKNOWN</td><td>confidence &ge; &tau;<sub>high</sub></td><td>MANUAL_ESCALATION</td><td>false</td></tr>
 *   <tr><td>UNKNOWN</td><td>&tau;<sub>low</sub> &le; confidence &lt; &tau;<sub>high</sub></td><td>WAIT</td><td>true</td></tr>
 *   <tr><td>UNKNOWN</td><td>confidence &lt; &tau;<sub>low</sub></td><td>MANUAL_ESCALATION</td><td>false</td></tr>
 *   <tr><td>null (no evidence)</td><td>confidence == 0.0</td><td>WAIT</td><td>true</td></tr>
 * </table>
 */
public class ThresholdRecoveryDecisionEngine implements RecoveryDecisionEngine {

    private static final ThreadLocal<DecimalFormat> NUMBER_FORMAT =
            ThreadLocal.withInitial(() -> new DecimalFormat("0.00##", DecimalFormatSymbols.getInstance(Locale.ROOT)));

    private final RecoveryDecisionConfig config;
    private final String highStr;
    private final String lowStr;

    public ThresholdRecoveryDecisionEngine(RecoveryDecisionConfig config) {
        this.config = Objects.requireNonNull(config, "config must not be null");
        this.highStr = formatNum(config.highThreshold());
        this.lowStr = formatNum(config.lowThreshold());
    }

    public ThresholdRecoveryDecisionEngine() {
        this(RecoveryDecisionConfig.DEFAULT);
    }

    @Override
    public RecoveryDecision decide(FusionResult fusionResult) {
        Objects.requireNonNull(fusionResult, "fusionResult must not be null");

        double confidence = fusionResult.getConfidence();
        ReportedState candidateState = fusionResult.getDecidedState();

        // 1. Guard against numerical anomalies
        if (Double.isNaN(confidence) || Double.isInfinite(confidence)) {
            return new RecoveryDecision(
                    RecoveryDecisionType.MANUAL_ESCALATION,
                    candidateState,
                    0.0,
                    config.lowThreshold(),
                    "Confidence is invalid (NaN or Infinite); cannot determine recovery decision",
                    false
            );
        }

        // 2. Handle empty evidence / no candidate state
        if (candidateState == null || (confidence == 0.0 && isAllScoresZero(fusionResult))) {
            return new RecoveryDecision(
                    RecoveryDecisionType.WAIT,
                    null,
                    0.0,
                    config.lowThreshold(),
                    "No evidence available; awaiting evidence collection",
                    true
            );
        }

        double tauHigh = config.highThreshold();
        double tauLow = config.lowThreshold();
        String confStr = formatNum(confidence);

        // 3. UNKNOWN Candidate State Policy
        if (candidateState == ReportedState.UNKNOWN) {
            if (confidence >= tauHigh) {
                return new RecoveryDecision(
                        RecoveryDecisionType.MANUAL_ESCALATION,
                        ReportedState.UNKNOWN,
                        confidence,
                        tauHigh,
                        String.format(Locale.ROOT, "UNKNOWN confidence %s >= high threshold %s; outcome indeterminate", confStr, highStr),
                        false
                );
            } else if (confidence < tauLow) {
                return new RecoveryDecision(
                        RecoveryDecisionType.MANUAL_ESCALATION,
                        ReportedState.UNKNOWN,
                        confidence,
                        tauLow,
                        String.format(Locale.ROOT, "UNKNOWN confidence %s is below low threshold %s", confStr, lowStr),
                        false
                );
            } else {
                return new RecoveryDecision(
                        RecoveryDecisionType.WAIT,
                        ReportedState.UNKNOWN,
                        confidence,
                        tauHigh,
                        String.format(Locale.ROOT, "UNKNOWN confidence %s is between low threshold %s and high threshold %s; awaiting further evidence", confStr, lowStr, highStr),
                        true
                );
            }
        }

        // 4. Known States: SUCCESS or FAILED
        if (confidence >= tauHigh) {
            RecoveryDecisionType decisionType = (candidateState == ReportedState.SUCCESS)
                    ? RecoveryDecisionType.VERIFY_SUCCESS
                    : RecoveryDecisionType.VERIFY_FAILURE;

            return new RecoveryDecision(
                    decisionType,
                    candidateState,
                    confidence,
                    tauHigh,
                    String.format(Locale.ROOT, "%s confidence %s >= high threshold %s", candidateState, confStr, highStr),
                    false
            );
        } else if (confidence < tauLow) {
            return new RecoveryDecision(
                    RecoveryDecisionType.MANUAL_ESCALATION,
                    candidateState,
                    confidence,
                    tauLow,
                    String.format(Locale.ROOT, "%s confidence %s is below low threshold %s", candidateState, confStr, lowStr),
                    false
            );
        } else {
            return new RecoveryDecision(
                    RecoveryDecisionType.WAIT,
                    candidateState,
                    confidence,
                    tauHigh,
                    String.format(Locale.ROOT, "%s confidence %s is between low threshold %s and high threshold %s", candidateState, confStr, lowStr, highStr),
                    true
            );
        }
    }

    public RecoveryDecisionConfig getConfig() {
        return config;
    }

    private boolean isAllScoresZero(FusionResult fusionResult) {
        if (fusionResult.getScoresByState() == null || fusionResult.getScoresByState().isEmpty()) {
            return true;
        }
        return fusionResult.getScoresByState().values().stream().allMatch(s -> s == null || s == 0.0);
    }

    private static String formatNum(double val) {
        return NUMBER_FORMAT.get().format(val);
    }
}
