package com.taef.core.learning;

/**
 * Configuration parameters for adaptive evidence source reliability updating.
 *
 * @param alpha exponential moving average learning rate in (0, 1]
 * @param min   minimum reliability floor
 * @param max   maximum reliability ceiling
 */
public record ReliabilityConfig(double alpha, double min, double max) {

    public static final double DEFAULT_ALPHA = 0.1;
    public static final double DEFAULT_MIN = 0.05;
    public static final double DEFAULT_MAX = 0.99;

    public ReliabilityConfig() {
        this(DEFAULT_ALPHA, DEFAULT_MIN, DEFAULT_MAX);
    }

    public ReliabilityConfig {
        if (!Double.isFinite(alpha) || alpha <= 0.0 || alpha > 1.0) {
            throw new IllegalArgumentException("alpha must be in (0, 1], got: " + alpha);
        }
        if (!Double.isFinite(min) || !Double.isFinite(max) || min >= max) {
            throw new IllegalArgumentException("min must be strictly less than max and finite: min=" + min + ", max=" + max);
        }
    }

    public static ReliabilityConfig defaultConfig() {
        return new ReliabilityConfig(DEFAULT_ALPHA, DEFAULT_MIN, DEFAULT_MAX);
    }
}

