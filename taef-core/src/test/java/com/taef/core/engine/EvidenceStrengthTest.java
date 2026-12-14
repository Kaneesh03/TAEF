package com.taef.core.engine;

import com.taef.core.model.Evidence;
import com.taef.core.model.FusionResult;
import com.taef.core.model.RecoveryDecisionType;
import com.taef.core.model.ReportedState;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static com.taef.core.model.ReportedState.*;
import static org.junit.jupiter.api.Assertions.*;

class EvidenceStrengthTest {
    private final Instant now = Instant.parse("2026-12-14T12:00:00Z");
    private final TrustAdaptiveFusionEngine engine = new TrustAdaptiveFusionEngine();
    private final ThresholdRecoveryDecisionEngine policy = new ThresholdRecoveryDecisionEngine();

    private Evidence report(String source, ReportedState state, double reliability, int age) {
        return new Evidence(source, "tx", state, now.minusSeconds(age), reliability);
    }

    private FusionResult fuse(Evidence... evidence) {
        return engine.fuse(List.of(evidence), now);
    }

    @Test
    void weakUnopposedReportsCannotAuthorizeRecoveryInEitherDirection() {
        for (var state : List.of(SUCCESS, FAILED)) {
            var result = fuse(report("a", state, 0.10, 0));
            assertEquals(1.0, result.getScoresByState().get(state));
            assertEquals(0.10, result.getConfidence());
            assertEquals(RecoveryDecisionType.MANUAL_ESCALATION, policy.decide(result).getDecision());
        }
    }

    @Test
    void agingAllReportsDecreasesConfidenceDespiteUnanimity() {
        var result = fuse(report("a", SUCCESS, 0.9, 70), report("b", SUCCESS, 0.9, 70));
        assertEquals(1 - Math.pow(1 - 0.9 * Math.exp(-0.7), 2), result.getConfidence(), 1e-12);
        assertEquals(RecoveryDecisionType.WAIT, policy.decide(result).getDecision());
    }

    @Test
    void repeatedReportsCannotCrossThresholdButDistinctSupportCan() {
        var a = report("a", SUCCESS, 0.7, 0);
        var repeated = fuse(a, a, a);
        assertEquals(0.7, repeated.getConfidence());
        assertEquals(RecoveryDecisionType.WAIT, policy.decide(repeated).getDecision());
        var confirmed = fuse(a, report("b", SUCCESS, 0.7, 0));
        assertEquals(0.91, confirmed.getConfidence(), 1e-12);
        assertEquals(RecoveryDecisionType.VERIFY_SUCCESS, policy.decide(confirmed).getDecision());
    }

    @Test
    void latestStateSupersedesAllPriorReportsInEitherOrder() {
        var old = report("a", FAILED, 1, 1);
        var fresh = report("a", SUCCESS, 0.6, 0);
        for (var result : List.of(fuse(old, fresh), fuse(fresh, old))) {
            assertEquals(0.0, result.getScoresByState().get(FAILED));
            assertEquals(0.6, result.getConfidence());
        }
        assertEquals(UNKNOWN, fuse(old, report("a", UNKNOWN, 0.9, 0)).getDecidedState());
    }

    @Test
    void contradictorySimultaneousReportsAreOrderIndependent() {
        var a = report("a", SUCCESS, 0.9, 0);
        var b = report("a", FAILED, 0.6, 0);
        for (var result : List.of(fuse(a, b), fuse(b, a))) {
            assertEquals(UNKNOWN, result.getDecidedState());
            assertEquals(0.6, result.getConfidence());
            assertEquals(RecoveryDecisionType.WAIT, policy.decide(result).getDecision());
        }
    }

    @Test
    void invalidAndWeightlessSourcesCannotBoostCorroboration() {
        var result = fuse(report("a", SUCCESS, 0.9, 0), report("b", FAILED, 0.9, 0),
                report("c", SUCCESS, 0, 0), report("d", SUCCESS, Double.NaN, 0),
                report("e", SUCCESS, Double.POSITIVE_INFINITY, 0),
                new Evidence("f", "tx", SUCCESS, null, 1), report(" ", SUCCESS, 1, 0));
        assertEquals(UNKNOWN, result.getDecidedState());
        assertEquals(0.5, result.getConfidence());
    }

    @Test
    void supportStillBoundsConfidenceWhenStrengthIsHigh() {
        var result = fuse(report("a", FAILED, 0.9, 0), report("b", SUCCESS, 0.6, 0));
        assertEquals(0.6, result.getConfidence(), 1e-12);
        assertEquals(RecoveryDecisionType.WAIT, policy.decide(result).getDecision());
    }
}
