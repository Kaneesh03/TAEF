package com.taef.core.engine;

/**
 * Immutable configuration parameters for the Recovery Decision Engine.
 *
 * <p>Thresholds:
 * <ul>
 *   <li>{@code highThreshold} (&tau;<sub>high</sub>) &mdash; minimum confidence required to verify
 *       a candidate state ({@code VERIFY_SUCCESS} or {@code VERIFY_FAILURE}). Default: {@code 0.85}.</li>
 *   <li>{@code lowThreshold} (&tau;<sub>low</sub>) &mdash; minimum confidence required to hold a transaction
 *       in {@code WAIT} state. Confidence below this value escalates to {@code MANUAL_ESCALATION}.
 *       Default: {@code 0.50}.</li>
 * </ul>
 *
 * <p>Valid range: {@code 0.0 <= lowThreshold < highThreshold <= 1.0}.
 */
public record RecoveryDecisionConfig(double highThreshold, double lowThreshold) {

    public static final double DEFAULT_HIGH_THRESHOLD = 0.85;
    public static final double DEFAULT_LOW_THRESHOLD = 0.50;

    public static final RecoveryDecisionConfig DEFAULT =
            new RecoveryDecisionConfig(DEFAULT_HIGH_THRESHOLD, DEFAULT_LOW_THRESHOLD);

    public RecoveryDecisionConfig {
        if (Double.isNaN(highThreshold) || Double.isInfinite(highThreshold)) {
            throw new IllegalArgumentException("High threshold must be a finite number: " + highThreshold);
        }
        if (Double.isNaN(lowThreshold) || Double.isInfinite(lowThreshold)) {
            throw new IllegalArgumentException("Low threshold must be a finite number: " + lowThreshold);
        }
        if (lowThreshold < 0.0 || lowThreshold > 1.0) {
            throw new IllegalArgumentException("Low threshold must be between 0.0 and 1.0: " + lowThreshold);
        }
        if (highThreshold < 0.0 || highThreshold > 1.0) {
            throw new IllegalArgumentException("High threshold must be between 0.0 and 1.0: " + highThreshold);
        }
        if (lowThreshold >= highThreshold) {
            throw new IllegalArgumentException(
                    "Low threshold (" + lowThreshold + ") must be strictly less than high threshold (" + highThreshold + ")");
        }
    }

    public RecoveryDecisionConfig() {
        this(DEFAULT_HIGH_THRESHOLD, DEFAULT_LOW_THRESHOLD);
    }
}
