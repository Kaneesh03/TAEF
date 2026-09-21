package com.taef.core.model;

/**
 * Enumerates the outcomes of a recovery execution attempt in Phase 5.
 */
public enum RecoveryExecutionStatus {

    /**
     * The recovery action was successfully applied and the transaction state
     * was transitioned through the {@link com.taef.core.engine.TransactionCoordinator}.
     */
    APPLIED,

    /**
     * The transaction was already in the intended target state.
     * The operation is idempotent; no state transition or event was created.
     */
    ALREADY_APPLIED,

    /**
     * The recovery decision was {@link RecoveryDecisionType#WAIT}.
     * No state transition was attempted; awaiting further evidence collection.
     */
    WAITING,

    /**
     * The state transition is not legally permitted from the transaction's current state
     * according to {@link com.taef.core.engine.StateTransitionValidator}, or the execution was rejected.
     */
    REJECTED
}
