package com.taef.core.engine;

import com.taef.core.model.FusionResult;
import com.taef.core.model.RecoveryDecision;

/**
 * Contract for evaluating fused empirical evidence and producing a deterministic
 * recovery decision for distributed transaction recovery.
 */
public interface RecoveryDecisionEngine {

    /**
     * Determines the appropriate recovery action based on the supplied fusion result.
     *
     * @param fusionResult the output from the evidence fusion engine (must not be null)
     * @return the recovery decision explaining the recommendation
     */
    RecoveryDecision decide(FusionResult fusionResult);
}
