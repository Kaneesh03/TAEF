package com.taef.core.engine;

import java.time.Duration;

/**
 * Defines the contract for recovery retry policies, evaluating retry
 * eligibility
 * and calculating backoff intervals for ambiguous/stuck transactions.
 */
public interface RecoveryRetryPolicy {

    /**
     * Determines whether another recovery attempt may be scheduled.
     *
     * @param currentAttempts number of recovery attempts already executed/scheduled
     * @return true if another attempt is permitted, false if retry budget is
     *         exhausted
     */
    boolean canRetry(int currentAttempts);

    /**
     * Computes the backoff duration before the next recovery attempt.
     *
     * @param currentAttempts number of recovery attempts already executed/scheduled
     * @return backoff delay
     */
    Duration computeBackoff(int currentAttempts);

    /**
     * @return maximum permitted recovery attempts
     */
    int getMaxAttempts();

    /**
     * @return initial backoff duration
     */
    Duration getInitialBackoff();

    /**
     * @return maximum backoff cap
     */
    Duration getMaxBackoff();

    /**
     * @return multiplier applied exponentially per attempt
     */
    double getBackoffMultiplier();
}
