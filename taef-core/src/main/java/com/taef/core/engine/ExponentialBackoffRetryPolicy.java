package com.taef.core.engine;

import java.time.Duration;
import java.util.Objects;

/**
 * Pure Java implementation of {@link RecoveryRetryPolicy} providing deterministic
 * exponential backoff without jitter.
 *
 * <p>Calculation: {@code delay = min(maxBackoff, initialBackoff * multiplier^currentAttempts)}.
 */
public class ExponentialBackoffRetryPolicy implements RecoveryRetryPolicy {

    public static final int DEFAULT_MAX_ATTEMPTS = 3;
    public static final Duration DEFAULT_INITIAL_BACKOFF = Duration.ofSeconds(2);
    public static final double DEFAULT_BACKOFF_MULTIPLIER = 2.0;
    public static final Duration DEFAULT_MAX_BACKOFF = Duration.ofSeconds(30);

    private final int maxAttempts;
    private final Duration initialBackoff;
    private final double backoffMultiplier;
    private final Duration maxBackoff;

    public ExponentialBackoffRetryPolicy() {
        this(DEFAULT_MAX_ATTEMPTS, DEFAULT_INITIAL_BACKOFF, DEFAULT_BACKOFF_MULTIPLIER, DEFAULT_MAX_BACKOFF);
    }

    public ExponentialBackoffRetryPolicy(int maxAttempts,
                                         Duration initialBackoff,
                                         double backoffMultiplier,
                                         Duration maxBackoff) {
        if (maxAttempts <= 0) {
            throw new IllegalArgumentException("maxAttempts must be greater than 0");
        }
        Objects.requireNonNull(initialBackoff, "initialBackoff must not be null");
        if (initialBackoff.isNegative() || initialBackoff.isZero()) {
            throw new IllegalArgumentException("initialBackoff must be positive");
        }
        if (backoffMultiplier < 1.0) {
            throw new IllegalArgumentException("backoffMultiplier must be at least 1.0");
        }
        Objects.requireNonNull(maxBackoff, "maxBackoff must not be null");
        if (maxBackoff.compareTo(initialBackoff) < 0) {
            throw new IllegalArgumentException("maxBackoff must be greater than or equal to initialBackoff");
        }

        this.maxAttempts = maxAttempts;
        this.initialBackoff = initialBackoff;
        this.backoffMultiplier = backoffMultiplier;
        this.maxBackoff = maxBackoff;
    }

    @Override
    public boolean canRetry(int currentAttempts) {
        return currentAttempts >= 0 && currentAttempts < maxAttempts;
    }

    @Override
    public Duration computeBackoff(int currentAttempts) {
        if (currentAttempts <= 0) {
            return initialBackoff;
        }

        double factor = Math.pow(backoffMultiplier, currentAttempts);
        long initialMillis = initialBackoff.toMillis();
        double computedMillis = initialMillis * factor;

        long maxMillis = maxBackoff.toMillis();
        if (computedMillis >= maxMillis || Double.isInfinite(computedMillis) || Double.isNaN(computedMillis)) {
            return maxBackoff;
        }

        return Duration.ofMillis((long) computedMillis);
    }

    @Override
    public int getMaxAttempts() {
        return maxAttempts;
    }

    @Override
    public Duration getInitialBackoff() {
        return initialBackoff;
    }

    @Override
    public Duration getMaxBackoff() {
        return maxBackoff;
    }

    @Override
    public double getBackoffMultiplier() {
        return backoffMultiplier;
    }
}
