package com.taef.core.learning;

/**
 * Mathematical engine for adaptive evidence source reliability updating using an
 * exponential moving average (EMA) toward verified transaction outcomes.
 *
 * <p>Update rule:
 * <pre>
 *   target = wasCorrect ? 1.0 : 0.0
 *   R_new = clamp(R + alpha * (target - R), min, max)
 * </pre>
 *
 * <p>Pure Java, thread-safe, and independent of framework libraries.
 */
public final class ReliabilityUpdater {

    private ReliabilityUpdater() {
        // Static utility
    }

    /**
     * Computes the updated reliability score for an evidence source based on empirical correctness.
     *
     * @param current    the current reliability score
     * @param wasCorrect whether the reported evidence matched the verified transaction outcome
     * @param alpha      learning rate in (0, 1]
     * @param min        lower bound clamp
     * @param max        upper bound clamp
     * @return clamped updated reliability score
     * @throws IllegalArgumentException if any input is non-finite, alpha not in (0,1], or min &gt;= max
     */
    public static double update(double current, boolean wasCorrect, double alpha, double min, double max) {
        if (!Double.isFinite(current) || !Double.isFinite(alpha) || !Double.isFinite(min) || !Double.isFinite(max)) {
            throw new IllegalArgumentException("All inputs to ReliabilityUpdater must be finite numbers");
        }
        if (alpha <= 0.0 || alpha > 1.0) {
            throw new IllegalArgumentException("alpha must be in (0, 1], got: " + alpha);
        }
        if (min >= max) {
            throw new IllegalArgumentException("min must be strictly less than max: min=" + min + ", max=" + max);
        }

        double target = wasCorrect ? 1.0 : 0.0;
        double updated = current + alpha * (target - current);
        return Math.max(min, Math.min(max, updated));
    }

    /**
     * Convenience overload utilizing a {@link ReliabilityConfig}.
     */
    public static double update(double current, boolean wasCorrect, ReliabilityConfig config) {
        ReliabilityConfig cfg = config != null ? config : ReliabilityConfig.defaultConfig();
        return update(current, wasCorrect, cfg.alpha(), cfg.min(), cfg.max());
    }
}

