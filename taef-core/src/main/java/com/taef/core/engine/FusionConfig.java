package com.taef.core.engine;

/**
 * Immutable configuration parameters for the Trust-Adaptive Evidence Fusion Engine.
 *
 * <p>Parameters:
 * <ul>
 *   <li>{@code lambda} (&lambda;) &mdash; recency decay rate parameter (per second). Controls how
 *       quickly evidence weight decays over elapsed time: {@code decay = exp(-lambda * deltaSeconds)}.
 *       Default: {@code 0.01} (approx. 50% decay after ~69 seconds).</li>
 *   <li>{@code beta} (&beta;) &mdash; corroboration scaling parameter. Controls the non-linear bonus
 *       granted when multiple independent sources corroborate the same state:
 *       {@code bonus = 1 + beta * log(1 + k)}. Default: {@code 0.5}.</li>
 * </ul>
 */
public record FusionConfig(double lambda, double beta) {

    public static final double DEFAULT_LAMBDA = 0.01;
    public static final double DEFAULT_BETA = 0.5;

    public static final FusionConfig DEFAULT = new FusionConfig(DEFAULT_LAMBDA, DEFAULT_BETA);

    public FusionConfig {
        if (lambda < 0.0 || Double.isNaN(lambda) || Double.isInfinite(lambda)) {
            throw new IllegalArgumentException("Lambda must be a non-negative finite number: " + lambda);
        }
        if (beta < 0.0 || Double.isNaN(beta) || Double.isInfinite(beta)) {
            throw new IllegalArgumentException("Beta must be a non-negative finite number: " + beta);
        }
    }

    public FusionConfig() {
        this(DEFAULT_LAMBDA, DEFAULT_BETA);
    }
}
