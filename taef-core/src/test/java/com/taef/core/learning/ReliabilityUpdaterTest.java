package com.taef.core.learning;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReliabilityUpdaterTest {

    private static final double TOLERANCE = 1e-9;
    private static final double DEFAULT_ALPHA = 0.1;
    private static final double MIN_BOUND = 0.05;
    private static final double MAX_BOUND = 0.99;

    @Test
    @DisplayName("start 0.80, wrong x3 -> 0.72, 0.648, 0.5832")
    void start80_wrongThreeTimes_decreasesToExactValues() {
        double r = 0.80;

        r = ReliabilityUpdater.update(r, false, DEFAULT_ALPHA, MIN_BOUND, MAX_BOUND);
        assertEquals(0.72, r, TOLERANCE);

        r = ReliabilityUpdater.update(r, false, DEFAULT_ALPHA, MIN_BOUND, MAX_BOUND);
        assertEquals(0.648, r, TOLERANCE);

        r = ReliabilityUpdater.update(r, false, DEFAULT_ALPHA, MIN_BOUND, MAX_BOUND);
        assertEquals(0.5832, r, TOLERANCE);
    }

    @Test
    @DisplayName("start 0.80, correct x3 -> 0.82, 0.838, 0.8542")
    void start80_correctThreeTimes_increasesToExactValues() {
        double r = 0.80;

        r = ReliabilityUpdater.update(r, true, DEFAULT_ALPHA, MIN_BOUND, MAX_BOUND);
        assertEquals(0.82, r, TOLERANCE);

        r = ReliabilityUpdater.update(r, true, DEFAULT_ALPHA, MIN_BOUND, MAX_BOUND);
        assertEquals(0.838, r, TOLERANCE);

        r = ReliabilityUpdater.update(r, true, DEFAULT_ALPHA, MIN_BOUND, MAX_BOUND);
        assertEquals(0.8542, r, TOLERANCE);
    }

    @Test
    @DisplayName("start 0.95, correct x3 -> 0.955, 0.9595, 0.96355")
    void start95_correctThreeTimes_increasesToExactValues() {
        double r = 0.95;

        r = ReliabilityUpdater.update(r, true, DEFAULT_ALPHA, MIN_BOUND, MAX_BOUND);
        assertEquals(0.955, r, TOLERANCE);

        r = ReliabilityUpdater.update(r, true, DEFAULT_ALPHA, MIN_BOUND, MAX_BOUND);
        assertEquals(0.9595, r, TOLERANCE);

        r = ReliabilityUpdater.update(r, true, DEFAULT_ALPHA, MIN_BOUND, MAX_BOUND);
        assertEquals(0.96355, r, TOLERANCE);
    }

    @Test
    @DisplayName("clamp: 0.05 stays >= 0.05 after wrong, 0.99 stays <= 0.99 after correct")
    void clamp_enforcesMinimumAndMaximumBounds() {
        double rLow = 0.05;
        double rLowUpdated = ReliabilityUpdater.update(rLow, false, DEFAULT_ALPHA, MIN_BOUND, MAX_BOUND);
        assertTrue(rLowUpdated >= 0.05, "Score must stay >= 0.05");
        assertEquals(0.05, rLowUpdated, TOLERANCE);

        double rHigh = 0.99;
        double rHighUpdated = ReliabilityUpdater.update(rHigh, true, DEFAULT_ALPHA, MIN_BOUND, MAX_BOUND);
        assertTrue(rHighUpdated <= 0.99, "Score must stay <= 0.99");
        assertEquals(0.99, rHighUpdated, TOLERANCE);
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.0, -0.1, -1.0, 1.1, 2.0, Double.NaN, Double.POSITIVE_INFINITY})
    @DisplayName("Invalid alpha throws IllegalArgumentException")
    void invalidAlpha_throwsIllegalArgumentException(double invalidAlpha) {
        assertThrows(IllegalArgumentException.class,
                () -> ReliabilityUpdater.update(0.8, true, invalidAlpha, MIN_BOUND, MAX_BOUND));
    }

    @Test
    @DisplayName("Invalid min/max configuration throws IllegalArgumentException")
    void invalidBounds_throwsIllegalArgumentException() {
        assertThrows(IllegalArgumentException.class,
                () -> ReliabilityUpdater.update(0.8, true, 0.1, 0.9, 0.8));

        assertThrows(IllegalArgumentException.class,
                () -> ReliabilityUpdater.update(0.8, true, 0.1, 0.5, 0.5));
    }
}
