package com.taef.core.engine;

import com.taef.core.model.Evidence;
import com.taef.core.model.FusionResult;
import com.taef.core.model.ReportedState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrustAdaptiveFusionEngineTest {

    private TrustAdaptiveFusionEngine engine;
    private Instant now;

    @BeforeEach
    void setUp() {
        engine = new TrustAdaptiveFusionEngine(new FusionConfig(0.01, 0.5));
        now = Instant.parse("2026-09-21T12:00:00Z");
    }

    @Test
    @DisplayName("1. Single SUCCESS evidence results in SUCCESS with strength-bounded confidence")
    void testSingleSuccessEvidence() {
        Evidence e = new Evidence("PAYMENT", "TX-1", ReportedState.SUCCESS, now, 0.9);
        FusionResult result = engine.fuse(List.of(e), now);

        assertEquals(ReportedState.SUCCESS, result.getDecidedState());
        assertEquals(0.90000, result.getConfidence(), 1e-9);
        assertEquals(1.0, result.getScoresByState().get(ReportedState.SUCCESS), 1e-9);
        assertEquals(0.0, result.getScoresByState().get(ReportedState.FAILED), 1e-9);
        assertEquals(0.0, result.getScoresByState().get(ReportedState.UNKNOWN), 1e-9);
    }

    @Test
    @DisplayName("2. Single FAILED evidence results in FAILED with strength-bounded confidence")
    void testSingleFailedEvidence() {
        Evidence e = new Evidence("PAYMENT", "TX-1", ReportedState.FAILED, now, 0.85);
        FusionResult result = engine.fuse(List.of(e), now);

        assertEquals(ReportedState.FAILED, result.getDecidedState());
        assertEquals(0.85000, result.getConfidence(), 1e-9);
        assertEquals(1.0, result.getScoresByState().get(ReportedState.FAILED), 1e-9);
        assertEquals(0.0, result.getScoresByState().get(ReportedState.SUCCESS), 1e-9);
    }

    @Test
    @DisplayName("3. Multiple sources agreeing on SUCCESS result in strength-bounded confidence")
    void testMultipleSourcesAgreeingSuccess() {
        Evidence e1 = new Evidence("PAYMENT", "TX-1", ReportedState.SUCCESS, now, 0.95);
        Evidence e2 = new Evidence("ORDER", "TX-1", ReportedState.SUCCESS, now, 0.90);
        Evidence e3 = new Evidence("INVENTORY", "TX-1", ReportedState.SUCCESS, now, 0.85);

        FusionResult result = engine.fuse(List.of(e1, e2, e3), now);

        assertEquals(ReportedState.SUCCESS, result.getDecidedState());
        assertEquals(0.99925, result.getConfidence(), 1e-9);
    }

    @Test
    @DisplayName("4. Multiple sources agreeing on FAILED result in strength-bounded confidence")
    void testMultipleSourcesAgreeingFailed() {
        Evidence e1 = new Evidence("PAYMENT", "TX-1", ReportedState.FAILED, now, 0.9);
        Evidence e2 = new Evidence("ORDER", "TX-1", ReportedState.FAILED, now, 0.8);

        FusionResult result = engine.fuse(List.of(e1, e2), now);

        assertEquals(ReportedState.FAILED, result.getDecidedState());
        assertEquals(0.98000, result.getConfidence(), 1e-9);
    }

    @Test
    @DisplayName("5. Conflicting evidence partitions confidence proportionally")
    void testConflictingEvidence() {
        Evidence e1 = new Evidence("SRC-A", "TX-1", ReportedState.SUCCESS, now, 0.9);
        Evidence e2 = new Evidence("SRC-B", "TX-1", ReportedState.FAILED, now, 0.9);

        FusionResult result = engine.fuse(List.of(e1, e2), now);

        // Equal reliability and equal corroboration (k=1) yields equal 0.5 support -> tie
        assertEquals(0.5, result.getScoresByState().get(ReportedState.SUCCESS), 1e-6);
        assertEquals(0.5, result.getScoresByState().get(ReportedState.FAILED), 1e-6);
        assertEquals(ReportedState.UNKNOWN, result.getDecidedState()); // tie yields UNKNOWN
    }

    @Test
    @DisplayName("6. Reliability differences favor the more reliable source")
    void testReliabilityDifferences() {
        Evidence e1 = new Evidence("SRC-A", "TX-1", ReportedState.SUCCESS, now, 0.95);
        Evidence e2 = new Evidence("SRC-B", "TX-1", ReportedState.FAILED, now, 0.50);

        FusionResult result = engine.fuse(List.of(e1, e2), now);

        assertEquals(ReportedState.SUCCESS, result.getDecidedState());
        assertTrue(result.getScoresByState().get(ReportedState.SUCCESS) > result.getScoresByState().get(ReportedState.FAILED));
    }

    @Test
    @DisplayName("7. Recency decay reduces influence of older evidence")
    void testRecencyDifferences() {
        // Source A reported SUCCESS 100 seconds ago; Source B reported FAILED just now (both same reliability 0.8)
        Evidence olderSuccess = new Evidence("SRC-A", "TX-1", ReportedState.SUCCESS, now.minusSeconds(100), 0.8);
        Evidence recentFailed = new Evidence("SRC-B", "TX-1", ReportedState.FAILED, now, 0.8);

        FusionResult result = engine.fuse(List.of(olderSuccess, recentFailed), now);

        // Recent FAILED has no decay, while older SUCCESS has exp(-0.01 * 100) = exp(-1) ~ 0.368
        assertEquals(ReportedState.FAILED, result.getDecidedState());
        assertTrue(result.getScoresByState().get(ReportedState.FAILED) > result.getScoresByState().get(ReportedState.SUCCESS));
    }

    @Test
    @DisplayName("8. Corroboration bonus rewards multiple agreeing independent sources")
    void testCorroborationBonus() {
        // Two independent sources for SUCCESS with 0.5 reliability each
        Evidence s1 = new Evidence("SRC-1", "TX-1", ReportedState.SUCCESS, now, 0.5);
        Evidence s2 = new Evidence("SRC-2", "TX-1", ReportedState.SUCCESS, now, 0.5);
        // Single source for FAILED with 1.0 reliability
        Evidence f1 = new Evidence("SRC-3", "TX-1", ReportedState.FAILED, now, 1.0);

        // For SUCCESS: sum = 1.0, bonus = 1 + 0.5 * ln(1 + 2) = 1 + 0.5 * 1.0986 = 1.5493 -> raw = 1.5493
        // For FAILED:  sum = 1.0, bonus = 1 + 0.5 * ln(1 + 1) = 1 + 0.5 * 0.6931 = 1.3466 -> raw = 1.3466
        FusionResult result = engine.fuse(List.of(s1, s2, f1), now);

        assertEquals(ReportedState.SUCCESS, result.getDecidedState());
        assertTrue(result.getScoresByState().get(ReportedState.SUCCESS) > result.getScoresByState().get(ReportedState.FAILED));
    }

    @Test
    @DisplayName("9. Duplicate records from the same source are not counted as multiple sources")
    void testDuplicateRecordsFromSameSource() {
        // PAYMENT reported SUCCESS at now-10s and at now
        Evidence first = new Evidence("PAYMENT", "TX-1", ReportedState.SUCCESS, now.minusSeconds(10), 0.9);
        Evidence latest = new Evidence("PAYMENT", "TX-1", ReportedState.SUCCESS, now, 0.9);

        // Single FAILED from ORDER with 0.9 reliability
        Evidence failed = new Evidence("ORDER", "TX-1", ReportedState.FAILED, now, 0.9);

        // If duplicates counted as 2 sources, SUCCESS would win via corroboration.
        // Because PAYMENT only counts once (k=1 for SUCCESS, k=1 for FAILED), both have raw score 0.9 * (1 + 0.5*ln(2)) -> exact tie!
        FusionResult result = engine.fuse(List.of(first, latest, failed), now);

        assertEquals(result.getScoresByState().get(ReportedState.SUCCESS),
                result.getScoresByState().get(ReportedState.FAILED), 1e-6);
    }

    @Test
    @DisplayName("10. UNKNOWN evidence is safely handled in normalization")
    void testUnknownEvidence() {
        Evidence e = new Evidence("PAYMENT", "TX-1", ReportedState.UNKNOWN, now, 0.7);
        FusionResult result = engine.fuse(List.of(e), now);

        assertEquals(ReportedState.UNKNOWN, result.getDecidedState());
        assertEquals(0.70000, result.getConfidence(), 1e-9);
        assertEquals(1.0, result.getScoresByState().get(ReportedState.UNKNOWN), 1e-9);
    }

    @Test
    @DisplayName("11. Empty evidence list returns UNKNOWN with 0.0 confidence")
    void testEmptyEvidenceList() {
        FusionResult result = engine.fuse(List.of(), now);

        assertEquals(ReportedState.UNKNOWN, result.getDecidedState());
        assertEquals(0.0, result.getConfidence(), 1e-9);
        assertEquals(0.0, result.getScoresByState().get(ReportedState.SUCCESS), 1e-9);
        assertEquals(0.0, result.getScoresByState().get(ReportedState.FAILED), 1e-9);
        assertEquals(0.0, result.getScoresByState().get(ReportedState.UNKNOWN), 1e-9);
    }

    @Test
    @DisplayName("12. Future timestamp is clamped safely with zero age (no exponential blowup)")
    void testFutureTimestamp() {
        Instant future = now.plusSeconds(3600);
        Evidence e = new Evidence("PAYMENT", "TX-1", ReportedState.SUCCESS, future, 0.8);

        FusionResult result = engine.fuse(List.of(e), now);

        assertEquals(ReportedState.SUCCESS, result.getDecidedState());
        assertEquals(0.80000, result.getConfidence(), 1e-9);
        assertTrue(Double.isFinite(result.getConfidence()));
    }

    @Test
    @DisplayName("13. Very old evidence decays gracefully without producing NaN")
    void testVeryOldEvidence() {
        Instant veryOld = now.minusSeconds(1_000_000);
        Evidence e1 = new Evidence("OLD", "TX-1", ReportedState.SUCCESS, veryOld, 0.9);
        Evidence e2 = new Evidence("NEW", "TX-1", ReportedState.FAILED, now, 0.8);

        FusionResult result = engine.fuse(List.of(e1, e2), now);

        assertEquals(ReportedState.FAILED, result.getDecidedState());
        assertEquals(0.8, result.getConfidence(), 1e-9);
        assertTrue(Double.isFinite(result.getConfidence()));
    }

    @Test
    @DisplayName("14. Reliability values outside [0.0, 1.0] are safely clamped")
    void testClampedReliability() {
        Evidence e1 = new Evidence("SRC-1", "TX-1", ReportedState.SUCCESS, now, 1.5);  // > 1.0
        Evidence e2 = new Evidence("SRC-2", "TX-1", ReportedState.FAILED, now, -0.5);  // < 0.0

        FusionResult result = engine.fuse(List.of(e1, e2), now);

        // e1 clamped to 1.0, e2 clamped to 0.0 -> SUCCESS wins completely
        assertEquals(ReportedState.SUCCESS, result.getDecidedState());
        assertEquals(1.00000, result.getConfidence(), 1e-9);
    }

    @Test
    @DisplayName("15. Normalization guarantees all state shares sum to 1.0")
    void testNormalizationSumToOne() {
        Evidence e1 = new Evidence("SRC-A", "TX-1", ReportedState.SUCCESS, now, 0.95);
        Evidence e2 = new Evidence("SRC-B", "TX-1", ReportedState.FAILED, now.minusSeconds(30), 0.75);
        Evidence e3 = new Evidence("SRC-C", "TX-1", ReportedState.UNKNOWN, now.minusSeconds(60), 0.60);

        FusionResult result = engine.fuse(List.of(e1, e2, e3), now);

        double sum = result.getScoresByState().values().stream().mapToDouble(Double::doubleValue).sum();
        assertEquals(1.0, sum, 1e-9);
    }

    @Test
    @DisplayName("16. Engine never produces NaN or Infinity for any combination of inputs")
    void testNoNanOrInfinity() {
        List<Evidence> list = new ArrayList<>();
        list.add(null);
        list.add(new Evidence("SRC", "TX-1", ReportedState.SUCCESS, now, 0.0));

        FusionResult result = engine.fuse(list, now);

        for (double score : result.getScoresByState().values()) {
            assertFalse(Double.isNaN(score));
            assertFalse(Double.isInfinite(score));
        }
    }

    @Test
    @DisplayName("17. Mathematical benchmark test: Source A (0.95), Source B (0.90) SUCCESS vs Source C (0.85) FAILED")
    void testMathematicalBenchmark() {
        // Given:
        // Source A: SUCCESS, reliability = 0.95, delta_t = 0
        // Source B: SUCCESS, reliability = 0.90, delta_t = 0
        // Source C: FAILED,  reliability = 0.85, delta_t = 0
        // lambda = 0.01, beta = 0.5
        //
        // Calculations:
        // SUCCESS: sum = 0.95 + 0.90 = 1.85, k=2, corroboration = 1 + 0.5 * ln(3) = 1 + 0.5 * 1.098612 = 1.549306
        // RawScore(SUCCESS) = 1.85 * 1.549306 = 2.866216
        //
        // FAILED: sum = 0.85, k=1, corroboration = 1 + 0.5 * ln(2) = 1 + 0.5 * 0.693147 = 1.346574
        // RawScore(FAILED) = 0.85 * 1.346574 = 1.144588
        //
        // Total = 2.866216 + 1.144588 = 4.010804
        // Expected Confidence(SUCCESS) = 2.866216 / 4.010804 = 0.714624
        // Expected Confidence(FAILED)  = 1.144588 / 4.010804 = 0.285376

        Evidence a = new Evidence("SOURCE_A", "TX-1", ReportedState.SUCCESS, now, 0.95);
        Evidence b = new Evidence("SOURCE_B", "TX-1", ReportedState.SUCCESS, now, 0.90);
        Evidence c = new Evidence("SOURCE_C", "TX-1", ReportedState.FAILED, now, 0.85);

        FusionResult result = engine.fuse(List.of(a, b, c), now);

        assertEquals(ReportedState.SUCCESS, result.getDecidedState());
        assertEquals(0.7146, result.getConfidence(), 0.001);
        assertEquals(0.7146, result.getScoresByState().get(ReportedState.SUCCESS), 0.001);
        assertEquals(0.2854, result.getScoresByState().get(ReportedState.FAILED), 0.001);
        assertEquals(0.0, result.getScoresByState().get(ReportedState.UNKNOWN), 1e-9);
    }

    @Test
    @DisplayName("18. Determinism: identical inputs and reference time produce bitwise identical results")
    void testDeterminism() {
        Evidence a = new Evidence("PAYMENT", "TX-1", ReportedState.SUCCESS, now, 0.95);
        Evidence b = new Evidence("ORDER", "TX-1", ReportedState.SUCCESS, now, 0.85);

        FusionResult r1 = engine.fuse(List.of(a, b), now);
        FusionResult r2 = engine.fuse(List.of(a, b), now);

        assertEquals(r1.getDecidedState(), r2.getDecidedState());
        assertEquals(r1.getConfidence(), r2.getConfidence());
        assertEquals(r1.getScoresByState(), r2.getScoresByState());
    }

    @Test
    @DisplayName("19. Fuse 5000 evidence items within the runtime budget")
    void testBatchPerformance() {
        List<Evidence> batch = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            ReportedState state = (i % 2 == 0) ? ReportedState.SUCCESS : ReportedState.FAILED;
            batch.add(new Evidence("SRC-" + i, "TX-PERF", state, now.minusSeconds(i % 100), 0.8));
        }

        long start = System.nanoTime();
        FusionResult result = engine.fuse(batch, now);
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

        assertNotNull(result);
        // 5000 items should fuse in well under 100ms in memory
        assertTrue(elapsedMillis < 200, "Elapsed: " + elapsedMillis + "ms");
    }
}
