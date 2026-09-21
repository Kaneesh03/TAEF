package com.taef.core.engine;

import com.taef.core.model.FusionResult;
import com.taef.core.model.RecoveryDecision;
import com.taef.core.model.RecoveryDecisionType;
import com.taef.core.model.ReportedState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThresholdRecoveryDecisionEngineTest {

    private ThresholdRecoveryDecisionEngine engine;
    private RecoveryDecisionConfig config;

    @BeforeEach
    void setUp() {
        config = new RecoveryDecisionConfig(0.85, 0.50);
        engine = new ThresholdRecoveryDecisionEngine(config);
    }

    @Test
    void testHighConfidenceSuccess_returnsVerifySuccess() {
        FusionResult result = new FusionResult(
                ReportedState.SUCCESS,
                0.94,
                Map.of(ReportedState.SUCCESS, 0.94, ReportedState.FAILED, 0.06, ReportedState.UNKNOWN, 0.0)
        );

        RecoveryDecision decision = engine.decide(result);

        assertNotNull(decision);
        assertEquals(RecoveryDecisionType.VERIFY_SUCCESS, decision.getDecision());
        assertEquals(ReportedState.SUCCESS, decision.getCandidateState());
        assertEquals(0.94, decision.getConfidence(), 1e-6);
        assertEquals(0.85, decision.getAppliedThreshold(), 1e-6);
        assertFalse(decision.isRequiresMoreEvidence());
        assertTrue(decision.getReason().contains("SUCCESS"));
        assertTrue(decision.getReason().contains("0.94"));
        assertTrue(decision.getReason().contains("0.85"));
    }

    @Test
    void testHighConfidenceFailed_returnsVerifyFailure() {
        FusionResult result = new FusionResult(
                ReportedState.FAILED,
                0.92,
                Map.of(ReportedState.SUCCESS, 0.08, ReportedState.FAILED, 0.92, ReportedState.UNKNOWN, 0.0)
        );

        RecoveryDecision decision = engine.decide(result);

        assertNotNull(decision);
        assertEquals(RecoveryDecisionType.VERIFY_FAILURE, decision.getDecision());
        assertEquals(ReportedState.FAILED, decision.getCandidateState());
        assertEquals(0.92, decision.getConfidence(), 1e-6);
        assertEquals(0.85, decision.getAppliedThreshold(), 1e-6);
        assertFalse(decision.isRequiresMoreEvidence());
        assertTrue(decision.getReason().contains("FAILED"));
        assertTrue(decision.getReason().contains("0.92"));
        assertTrue(decision.getReason().contains("0.85"));
    }

    @Test
    void testLowConfidenceSuccess_returnsManualEscalation() {
        FusionResult result = new FusionResult(
                ReportedState.SUCCESS,
                0.45,
                Map.of(ReportedState.SUCCESS, 0.45, ReportedState.FAILED, 0.40, ReportedState.UNKNOWN, 0.15)
        );

        RecoveryDecision decision = engine.decide(result);

        assertNotNull(decision);
        assertEquals(RecoveryDecisionType.MANUAL_ESCALATION, decision.getDecision());
        assertEquals(ReportedState.SUCCESS, decision.getCandidateState());
        assertEquals(0.45, decision.getConfidence(), 1e-6);
        assertEquals(0.50, decision.getAppliedThreshold(), 1e-6);
        assertFalse(decision.isRequiresMoreEvidence());
        assertTrue(decision.getReason().contains("below low threshold 0.50"));
    }

    @Test
    void testLowConfidenceFailed_returnsManualEscalation() {
        FusionResult result = new FusionResult(
                ReportedState.FAILED,
                0.40,
                Map.of(ReportedState.SUCCESS, 0.35, ReportedState.FAILED, 0.40, ReportedState.UNKNOWN, 0.25)
        );

        RecoveryDecision decision = engine.decide(result);

        assertNotNull(decision);
        assertEquals(RecoveryDecisionType.MANUAL_ESCALATION, decision.getDecision());
        assertEquals(ReportedState.FAILED, decision.getCandidateState());
        assertEquals(0.40, decision.getConfidence(), 1e-6);
        assertEquals(0.50, decision.getAppliedThreshold(), 1e-6);
        assertFalse(decision.isRequiresMoreEvidence());
        assertTrue(decision.getReason().contains("below low threshold 0.50"));
    }

    @Test
    void testMidConfidenceSuccess_returnsWait() {
        FusionResult result = new FusionResult(
                ReportedState.SUCCESS,
                0.72,
                Map.of(ReportedState.SUCCESS, 0.72, ReportedState.FAILED, 0.28, ReportedState.UNKNOWN, 0.0)
        );

        RecoveryDecision decision = engine.decide(result);

        assertNotNull(decision);
        assertEquals(RecoveryDecisionType.WAIT, decision.getDecision());
        assertEquals(ReportedState.SUCCESS, decision.getCandidateState());
        assertEquals(0.72, decision.getConfidence(), 1e-6);
        assertEquals(0.85, decision.getAppliedThreshold(), 1e-6);
        assertTrue(decision.isRequiresMoreEvidence());
        assertTrue(decision.getReason().contains("between low threshold 0.50 and high threshold 0.85"));
    }

    @Test
    void testMidConfidenceFailed_returnsWait() {
        FusionResult result = new FusionResult(
                ReportedState.FAILED,
                0.68,
                Map.of(ReportedState.SUCCESS, 0.32, ReportedState.FAILED, 0.68, ReportedState.UNKNOWN, 0.0)
        );

        RecoveryDecision decision = engine.decide(result);

        assertNotNull(decision);
        assertEquals(RecoveryDecisionType.WAIT, decision.getDecision());
        assertEquals(ReportedState.FAILED, decision.getCandidateState());
        assertEquals(0.68, decision.getConfidence(), 1e-6);
        assertEquals(0.85, decision.getAppliedThreshold(), 1e-6);
        assertTrue(decision.isRequiresMoreEvidence());
        assertTrue(decision.getReason().contains("between low threshold 0.50 and high threshold 0.85"));
    }

    @Test
    void testUnknownDominantHighConfidence_returnsManualEscalation() {
        FusionResult result = new FusionResult(
                ReportedState.UNKNOWN,
                0.90,
                Map.of(ReportedState.SUCCESS, 0.05, ReportedState.FAILED, 0.05, ReportedState.UNKNOWN, 0.90)
        );

        RecoveryDecision decision = engine.decide(result);

        assertNotNull(decision);
        assertEquals(RecoveryDecisionType.MANUAL_ESCALATION, decision.getDecision());
        assertEquals(ReportedState.UNKNOWN, decision.getCandidateState());
        assertEquals(0.90, decision.getConfidence(), 1e-6);
        assertFalse(decision.isRequiresMoreEvidence());
        assertTrue(decision.getReason().contains("indeterminate"));
    }

    @Test
    void testUnknownMidConfidence_returnsWait() {
        FusionResult result = new FusionResult(
                ReportedState.UNKNOWN,
                0.65,
                Map.of(ReportedState.SUCCESS, 0.20, ReportedState.FAILED, 0.15, ReportedState.UNKNOWN, 0.65)
        );

        RecoveryDecision decision = engine.decide(result);

        assertNotNull(decision);
        assertEquals(RecoveryDecisionType.WAIT, decision.getDecision());
        assertEquals(ReportedState.UNKNOWN, decision.getCandidateState());
        assertEquals(0.65, decision.getConfidence(), 1e-6);
        assertTrue(decision.isRequiresMoreEvidence());
        assertTrue(decision.getReason().contains("awaiting further evidence"));
    }

    @Test
    void testUnknownLowConfidence_returnsManualEscalation() {
        FusionResult result = new FusionResult(
                ReportedState.UNKNOWN,
                0.40,
                Map.of(ReportedState.SUCCESS, 0.30, ReportedState.FAILED, 0.30, ReportedState.UNKNOWN, 0.40)
        );

        RecoveryDecision decision = engine.decide(result);

        assertNotNull(decision);
        assertEquals(RecoveryDecisionType.MANUAL_ESCALATION, decision.getDecision());
        assertEquals(ReportedState.UNKNOWN, decision.getCandidateState());
        assertEquals(0.40, decision.getConfidence(), 1e-6);
        assertFalse(decision.isRequiresMoreEvidence());
        assertTrue(decision.getReason().contains("below low threshold 0.50"));
    }

    @Test
    void testExactlyHighThreshold_returnsVerify() {
        FusionResult result = new FusionResult(
                ReportedState.SUCCESS,
                0.85,
                Map.of(ReportedState.SUCCESS, 0.85, ReportedState.FAILED, 0.15, ReportedState.UNKNOWN, 0.0)
        );

        RecoveryDecision decision = engine.decide(result);

        assertNotNull(decision);
        assertEquals(RecoveryDecisionType.VERIFY_SUCCESS, decision.getDecision());
        assertEquals(0.85, decision.getConfidence(), 1e-6);
        assertFalse(decision.isRequiresMoreEvidence());
    }

    @Test
    void testExactlyLowThreshold_returnsWait() {
        FusionResult result = new FusionResult(
                ReportedState.SUCCESS,
                0.50,
                Map.of(ReportedState.SUCCESS, 0.50, ReportedState.FAILED, 0.50, ReportedState.UNKNOWN, 0.0)
        );

        RecoveryDecision decision = engine.decide(result);

        assertNotNull(decision);
        assertEquals(RecoveryDecisionType.WAIT, decision.getDecision());
        assertEquals(0.50, decision.getConfidence(), 1e-6);
        assertTrue(decision.isRequiresMoreEvidence());
    }

    @Test
    void testEmptyEvidenceResult_returnsWait() {
        FusionResult result = new FusionResult(
                null,
                0.0,
                Map.of(ReportedState.SUCCESS, 0.0, ReportedState.FAILED, 0.0, ReportedState.UNKNOWN, 0.0)
        );

        RecoveryDecision decision = engine.decide(result);

        assertNotNull(decision);
        assertEquals(RecoveryDecisionType.WAIT, decision.getDecision());
        assertNull(decision.getCandidateState());
        assertEquals(0.0, decision.getConfidence(), 1e-6);
        assertTrue(decision.isRequiresMoreEvidence());
        assertTrue(decision.getReason().contains("No evidence available"));
    }

    @Test
    void testNullFusionResult_throwsNullPointerException() {
        assertThrows(NullPointerException.class, () -> engine.decide(null));
    }

    @Test
    void testNanConfidence_returnsManualEscalationSafely() {
        FusionResult result = new FusionResult(
                ReportedState.SUCCESS,
                Double.NaN,
                Map.of(ReportedState.SUCCESS, Double.NaN)
        );

        RecoveryDecision decision = engine.decide(result);

        assertNotNull(decision);
        assertEquals(RecoveryDecisionType.MANUAL_ESCALATION, decision.getDecision());
        assertFalse(decision.isRequiresMoreEvidence());
        assertTrue(decision.getReason().contains("NaN or Infinite"));
    }

    @Test
    void testDeterministicOutput_producesIdenticalDecision() {
        FusionResult result = new FusionResult(
                ReportedState.SUCCESS,
                0.88,
                Map.of(ReportedState.SUCCESS, 0.88, ReportedState.FAILED, 0.12, ReportedState.UNKNOWN, 0.0)
        );

        RecoveryDecision d1 = engine.decide(result);
        RecoveryDecision d2 = engine.decide(result);

        assertEquals(d1, d2);
        assertEquals(d1.hashCode(), d2.hashCode());
        assertEquals(d1.toString(), d2.toString());
    }

    @Test
    void testConfigValidation_rejectsInvalidThresholds() {
        // negative low threshold
        assertThrows(IllegalArgumentException.class, () -> new RecoveryDecisionConfig(0.85, -0.1));
        // low > 1.0
        assertThrows(IllegalArgumentException.class, () -> new RecoveryDecisionConfig(1.2, 1.1));
        // high > 1.0
        assertThrows(IllegalArgumentException.class, () -> new RecoveryDecisionConfig(1.1, 0.5));
        // low >= high
        assertThrows(IllegalArgumentException.class, () -> new RecoveryDecisionConfig(0.80, 0.80));
        assertThrows(IllegalArgumentException.class, () -> new RecoveryDecisionConfig(0.70, 0.80));
        // NaN / Infinite
        assertThrows(IllegalArgumentException.class, () -> new RecoveryDecisionConfig(Double.NaN, 0.50));
        assertThrows(IllegalArgumentException.class, () -> new RecoveryDecisionConfig(0.85, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new RecoveryDecisionConfig(Double.POSITIVE_INFINITY, 0.50));
    }

    @Test
    void testDefaultConfig_hasSensibleDefaults() {
        RecoveryDecisionConfig defaultConfig = new RecoveryDecisionConfig();

        assertEquals(0.85, defaultConfig.highThreshold(), 1e-6);
        assertEquals(0.50, defaultConfig.lowThreshold(), 1e-6);
    }

    @Test
    void testDoesNotMutateFusionResult() {
        Map<ReportedState, Double> scores = Map.of(ReportedState.SUCCESS, 0.90, ReportedState.FAILED, 0.10);
        FusionResult result = new FusionResult(ReportedState.SUCCESS, 0.90, scores);

        engine.decide(result);

        assertEquals(ReportedState.SUCCESS, result.getDecidedState());
        assertEquals(0.90, result.getConfidence(), 1e-6);
        assertEquals(scores, result.getScoresByState());
    }

    @Test
    void testTimeComplexityIsO1() {
        FusionResult result = new FusionResult(
                ReportedState.SUCCESS,
                0.91,
                Map.of(ReportedState.SUCCESS, 0.91, ReportedState.FAILED, 0.09, ReportedState.UNKNOWN, 0.0)
        );

        // Warmup
        for (int i = 0; i < 1_000; i++) {
            engine.decide(result);
        }

        long start = System.nanoTime();
        for (int i = 0; i < 20_000; i++) {
            engine.decide(result);
        }
        long durationMs = (System.nanoTime() - start) / 1_000_000;

        // 20,000 pure O(1) decision evaluations should complete in < 200ms
        assertTrue(durationMs < 200, "Expected 20,000 decisions to take < 200ms, took: " + durationMs + "ms");
    }
}
