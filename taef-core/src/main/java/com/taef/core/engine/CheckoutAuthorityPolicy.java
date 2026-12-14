package com.taef.core.engine;

import com.taef.core.model.FusionResult;
import com.taef.core.model.RecoveryDecision;
import com.taef.core.model.RecoveryDecisionType;
import com.taef.core.model.ReportedState;

/** A veto on automatic verification. Never upgrades a wait or an escalation. */
public record CheckoutAuthorityPolicy(FusionResult payment, FusionResult inventory, FusionResult order) {
    public RecoveryDecision apply(RecoveryDecision proposed) {
        ReportedState required = switch (proposed.getDecision()) {
            case VERIFY_SUCCESS -> ReportedState.SUCCESS;
            case VERIFY_FAILURE -> ReportedState.FAILED;
            default -> null;
        };
        if (required == null) return proposed;

        String reason = check("Payment", payment, required, proposed.getAppliedThreshold());
        if (reason == null) reason = check("Inventory", inventory, required, RecoveryDecisionConfig.DEFAULT_LOW_THRESHOLD);
        if (reason == null) reason = check("Order", order, required, RecoveryDecisionConfig.DEFAULT_LOW_THRESHOLD);
        if (reason == null) return proposed;
        return new RecoveryDecision(RecoveryDecisionType.WAIT, proposed.getCandidateState(),
                proposed.getConfidence(), proposed.getAppliedThreshold(), reason, true);
    }

    private static String check(String role, FusionResult observation, ReportedState required, double minimum) {
        if (observation == null || observation.getDecidedState() == ReportedState.UNKNOWN) {
            return role + " confirmation missing or unknown. Waiting for fresh evidence.";
        }
        if (observation.getDecidedState() != required) {
            return role + " reported " + observation.getDecidedState() + ". Cannot verify " + required + ".";
        }
        if (!Double.isFinite(observation.getConfidence()) || observation.getConfidence() < minimum) {
            return role + " evidence strength below " + minimum + ". Waiting for fresh evidence.";
        }
        return null;
    }
}
