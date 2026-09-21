package com.taef.core.engine;

import com.taef.core.model.RecoveryDecision;
import com.taef.core.model.RecoveryDecisionType;
import com.taef.core.model.RecoveryExecutionResult;
import com.taef.core.model.RecoveryExecutionStatus;
import com.taef.core.model.TransactionState;

import java.util.Objects;

/**
 * Standard framework-independent implementation of {@link RecoveryOrchestrator}.
 *
 * <p>Enforces:
 * <ul>
 *   <li><b>State Machine Authority:</b> Transitions must pass {@link StateTransitionValidator#isLegal(TransactionState, TransactionState)}
 *       and execute strictly through {@link TransactionCoordinator#transitionTo(String, TransactionState, String)}.</li>
 *   <li><b>Idempotency:</b> Repeated executions where the transaction is already in the target state
 *       return {@link RecoveryExecutionStatus#ALREADY_APPLIED} without modifying state or generating duplicate events.</li>
 *   <li><b>Wait Non-Interference:</b> A {@link RecoveryDecisionType#WAIT} decision yields {@link RecoveryExecutionStatus#WAITING}
 *       and leaves transaction state unmodified.</li>
 *   <li><b>Illegal Transition Guard:</b> If a state transition is not allowed from the current state,
 *       the attempt is rejected with {@link RecoveryExecutionStatus#REJECTED} and current state is preserved.</li>
 * </ul>
 */
public class StandardRecoveryOrchestrator implements RecoveryOrchestrator {

    @Override
    public RecoveryExecutionResult execute(
            String transactionId,
            RecoveryDecision decision,
            TransactionCoordinator coordinator) {
        Objects.requireNonNull(transactionId, "transactionId must not be null");
        Objects.requireNonNull(decision, "decision must not be null");
        Objects.requireNonNull(coordinator, "coordinator must not be null");

        TransactionState currentState = coordinator.getState(transactionId);
        RecoveryDecisionType decisionType = decision.getDecision();

        // 1. Decision is WAIT: no state transition attempted
        if (decisionType == RecoveryDecisionType.WAIT) {
            return new RecoveryExecutionResult(
                    transactionId,
                    decision,
                    RecoveryExecutionStatus.WAITING,
                    currentState,
                    currentState,
                    "Recovery decision is WAIT; awaiting more evidence (" + decision.getReason() + ")"
            );
        }

        // 2. Map decision to intended target transaction state
        TransactionState targetState = mapToTargetState(decisionType);

        // 3. Idempotency protection: transaction is already in target state
        if (currentState == targetState) {
            return new RecoveryExecutionResult(
                    transactionId,
                    decision,
                    RecoveryExecutionStatus.ALREADY_APPLIED,
                    currentState,
                    currentState,
                    "Transaction is already in target state " + targetState + "; no transition required"
            );
        }

        // 4. Validate transition legality against StateTransitionValidator
        if (!StateTransitionValidator.isLegal(currentState, targetState)) {
            return new RecoveryExecutionResult(
                    transactionId,
                    decision,
                    RecoveryExecutionStatus.REJECTED,
                    currentState,
                    currentState,
                    "Illegal transition from " + currentState + " to " + targetState + " for decision " + decisionType
            );
        }

        // 5. Execute state transition via TransactionCoordinator
        try {
            coordinator.transitionTo(transactionId, targetState, decision.getReason());
            return new RecoveryExecutionResult(
                    transactionId,
                    decision,
                    RecoveryExecutionStatus.APPLIED,
                    currentState,
                    targetState,
                    "Successfully transitioned to " + targetState + ": " + decision.getReason()
            );
        } catch (Exception e) {
            return new RecoveryExecutionResult(
                    transactionId,
                    decision,
                    RecoveryExecutionStatus.REJECTED,
                    currentState,
                    currentState,
                    "Execution failed during coordinator transition: " + e.getMessage()
            );
        }
    }

    private TransactionState mapToTargetState(RecoveryDecisionType decisionType) {
        return switch (decisionType) {
            case VERIFY_SUCCESS -> TransactionState.VERIFIED_SUCCESS;
            case VERIFY_FAILURE -> TransactionState.VERIFIED_FAILURE;
            case MANUAL_ESCALATION -> TransactionState.MANUAL_ESCALATION;
            case WAIT -> throw new IllegalArgumentException("WAIT does not map to a target state");
        };
    }
}
