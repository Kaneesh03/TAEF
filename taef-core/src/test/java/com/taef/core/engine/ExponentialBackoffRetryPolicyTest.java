package com.taef.core.engine;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExponentialBackoffRetryPolicyTest {

    @Test
    @DisplayName("Default constructor initializes with specified default parameters")
    void testDefaultConstructorParameters() {
        ExponentialBackoffRetryPolicy policy = new ExponentialBackoffRetryPolicy();

        assertEquals(3, policy.getMaxAttempts());
        assertEquals(Duration.ofSeconds(2), policy.getInitialBackoff());
        assertEquals(2.0, policy.getBackoffMultiplier(), 0.001);
        assertEquals(Duration.ofSeconds(30), policy.getMaxBackoff());
    }

    @Test
    @DisplayName("Invalid constructor parameters throw IllegalArgumentException")
    void testConstructorValidation() {
        IllegalArgumentException e1 = assertThrows(IllegalArgumentException.class,
                () -> new ExponentialBackoffRetryPolicy(0, Duration.ofSeconds(1), 2.0, Duration.ofSeconds(10)));
        assertTrue(e1.getMessage().contains("maxAttempts must be greater than 0"));

        IllegalArgumentException e2 = assertThrows(IllegalArgumentException.class,
                () -> new ExponentialBackoffRetryPolicy(3, Duration.ZERO, 2.0, Duration.ofSeconds(10)));
        assertTrue(e2.getMessage().contains("initialBackoff must be positive"));

        IllegalArgumentException e3 = assertThrows(IllegalArgumentException.class,
                () -> new ExponentialBackoffRetryPolicy(3, Duration.ofSeconds(1), 0.5, Duration.ofSeconds(10)));
        assertTrue(e3.getMessage().contains("backoffMultiplier must be at least 1.0"));

        IllegalArgumentException e4 = assertThrows(IllegalArgumentException.class,
                () -> new ExponentialBackoffRetryPolicy(3, Duration.ofSeconds(10), 2.0, Duration.ofSeconds(5)));
        assertTrue(e4.getMessage().contains("maxBackoff must be greater than or equal to initialBackoff"));
    }

    @Test
    @DisplayName("canRetry accurately evaluates attempt boundaries against maxAttempts")
    void testCanRetryBoundaries() {
        ExponentialBackoffRetryPolicy policy = new ExponentialBackoffRetryPolicy(3, Duration.ofSeconds(1), 2.0, Duration.ofSeconds(10));

        assertFalse(policy.canRetry(-1));
        assertTrue(policy.canRetry(0));
        assertTrue(policy.canRetry(1));
        assertTrue(policy.canRetry(2));
        assertFalse(policy.canRetry(3));
        assertFalse(policy.canRetry(4));
    }

    @Test
    @DisplayName("computeBackoff produces deterministic exponential calculations and clamps to maxBackoff")
    void testComputeBackoffCalculations() {
        ExponentialBackoffRetryPolicy policy = new ExponentialBackoffRetryPolicy();

        // Attempt <= 0 returns initial backoff (2s)
        assertEquals(Duration.ofSeconds(2), policy.computeBackoff(-1));
        assertEquals(Duration.ofSeconds(2), policy.computeBackoff(0));

        // Exponential growth: 2s * 2^1 = 4s
        assertEquals(Duration.ofSeconds(4), policy.computeBackoff(1));

        // 2s * 2^2 = 8s
        assertEquals(Duration.ofSeconds(8), policy.computeBackoff(2));

        // 2s * 2^3 = 16s
        assertEquals(Duration.ofSeconds(16), policy.computeBackoff(3));

        // 2s * 2^4 = 32s -> clamped to maxBackoff 30s
        assertEquals(Duration.ofSeconds(30), policy.computeBackoff(4));

        // Large attempts clamped to maxBackoff
        assertEquals(Duration.ofSeconds(30), policy.computeBackoff(10));
        assertEquals(Duration.ofSeconds(30), policy.computeBackoff(100));
    }

    @Test
    @DisplayName("Custom policy with non-integer multiplier behaves predictably")
    void testCustomMultiplierPolicy() {
        ExponentialBackoffRetryPolicy policy = new ExponentialBackoffRetryPolicy(
                5,
                Duration.ofMillis(500),
                1.5,
                Duration.ofSeconds(5)
        );

        assertTrue(policy.canRetry(4));
        assertFalse(policy.canRetry(5));

        // Attempt 0: 500ms
        assertEquals(Duration.ofMillis(500), policy.computeBackoff(0));
        // Attempt 1: 500 * 1.5 = 750ms
        assertEquals(Duration.ofMillis(750), policy.computeBackoff(1));
        // Attempt 2: 500 * 2.25 = 1125ms
        assertEquals(Duration.ofMillis(1125), policy.computeBackoff(2));
    }
}
