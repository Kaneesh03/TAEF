package com.taef.core.engine;

import com.taef.core.model.FusionResult;
import com.taef.core.model.RecoveryDecision;
import com.taef.core.model.ReportedState;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.taef.core.model.RecoveryDecisionType.*;
import static com.taef.core.model.ReportedState.*;
import static org.junit.jupiter.api.Assertions.*;

class CheckoutAuthorityPolicyTest {
    private final ThresholdRecoveryDecisionEngine engine = new ThresholdRecoveryDecisionEngine();
    private final FusionResult success = report(SUCCESS, 0.95);
    private final FusionResult failure = report(FAILED, 0.95);

    private static FusionResult report(ReportedState state, double strength) {
        return new FusionResult(state, strength, Map.of(state, 1.0));
    }

    private void assertWait(CheckoutAuthorityPolicy policy, RecoveryDecision proposed, String role) {
        var result = policy.apply(proposed);
        assertEquals(WAIT, result.getDecision());
        assertTrue(result.isRequiresMoreEvidence());
        assertEquals(proposed.getConfidence(), result.getConfidence());
        assertTrue(result.getReason().contains(role), result.getReason());
    }

    @Test
    void paymentVetoWorksInBothDirections() {
        assertWait(new CheckoutAuthorityPolicy(failure, success, success), engine.decide(success), "Payment");
        assertWait(new CheckoutAuthorityPolicy(success, failure, failure), engine.decide(failure), "Payment");
    }

    @Test
    void absentOrUnknownConfirmationCannotAuthorizeEitherAction() {
        for (var winning : new FusionResult[]{success, failure}) {
            var proposed = engine.decide(winning);
            assertWait(new CheckoutAuthorityPolicy(null, winning, winning), proposed, "Payment");
            assertWait(new CheckoutAuthorityPolicy(winning, report(UNKNOWN, 1), winning), proposed, "Inventory");
            assertWait(new CheckoutAuthorityPolicy(winning, winning, null), proposed, "Order");
        }
    }

    @Test
    void everyRoleMustMeetItsOwnMinimum() {
        var proposed = engine.decide(success);
        assertWait(new CheckoutAuthorityPolicy(report(SUCCESS, .849), success, success), proposed, "Payment");
        assertWait(new CheckoutAuthorityPolicy(success, report(SUCCESS, .49), success), proposed, "Inventory");
        assertWait(new CheckoutAuthorityPolicy(success, success, report(SUCCESS, .49)), proposed, "Order");
        var valid = new CheckoutAuthorityPolicy(report(SUCCESS, .85), report(SUCCESS, .50), success);
        assertSame(proposed, valid.apply(proposed));
    }

    @Test
    void paidOrdersRequireStockAndOrderConfirmation() {
        var proposed = engine.decide(success);
        assertWait(new CheckoutAuthorityPolicy(success, failure, success), proposed, "Inventory");
        assertWait(new CheckoutAuthorityPolicy(success, success, failure), proposed, "Order");
    }

    @Test
    void cannotUpgradeUncertainDecisions() {
        var policy = new CheckoutAuthorityPolicy(success, success, success);
        for (double confidence : new double[]{.7, .1}) {
            var proposed = engine.decide(report(SUCCESS, confidence));
            assertSame(proposed, policy.apply(proposed));
        }
    }

    @Test
    void confirmedFailureCanBeCompensated() {
        var policy = new CheckoutAuthorityPolicy(failure, failure, failure);
        assertEquals(VERIFY_FAILURE, policy.apply(engine.decide(failure)).getDecision());
    }
}
