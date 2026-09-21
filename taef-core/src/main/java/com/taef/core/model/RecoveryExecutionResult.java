package com.taef.core.model;

import java.util.Objects;

/**
 * Immutable result model returned after an orchestration attempt by the
 * {@link com.taef.core.engine.RecoveryOrchestrator}.
 *
 * <p>Encapsulates the decision received, the execution status, the transaction state
 * before and after the attempt, a descriptive explanation, and convenience query methods.
 */
public final class RecoveryExecutionResult {

    private final String transactionId;
    private final RecoveryDecision decision;
    private final RecoveryExecutionStatus status;
    private final TransactionState stateBefore;
    private final TransactionState stateAfter;
    private final String reason;

    public RecoveryExecutionResult(
            String transactionId,
            RecoveryDecision decision,
            RecoveryExecutionStatus status,
            TransactionState stateBefore,
            TransactionState stateAfter,
            String reason) {
        this.transactionId = Objects.requireNonNull(transactionId, "transactionId must not be null");
        this.decision = Objects.requireNonNull(decision, "decision must not be null");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.stateBefore = Objects.requireNonNull(stateBefore, "stateBefore must not be null");
        this.stateAfter = Objects.requireNonNull(stateAfter, "stateAfter must not be null");
        this.reason = Objects.requireNonNull(reason, "reason must not be null");
    }

    public String getTransactionId() {
        return transactionId;
    }

    public RecoveryDecision getDecision() {
        return decision;
    }

    public RecoveryExecutionStatus getStatus() {
        return status;
    }

    public TransactionState getStateBefore() {
        return stateBefore;
    }

    public TransactionState getStateAfter() {
        return stateAfter;
    }

    public String getReason() {
        return reason;
    }

    public boolean isApplied() {
        return status == RecoveryExecutionStatus.APPLIED;
    }

    public boolean isIdempotent() {
        return status == RecoveryExecutionStatus.ALREADY_APPLIED;
    }

    public boolean isWaiting() {
        return status == RecoveryExecutionStatus.WAITING;
    }

    public boolean isRejected() {
        return status == RecoveryExecutionStatus.REJECTED;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RecoveryExecutionResult that)) return false;
        return Objects.equals(transactionId, that.transactionId)
                && Objects.equals(decision, that.decision)
                && status == that.status
                && stateBefore == that.stateBefore
                && stateAfter == that.stateAfter
                && Objects.equals(reason, that.reason);
    }

    @Override
    public int hashCode() {
        return Objects.hash(transactionId, decision, status, stateBefore, stateAfter, reason);
    }

    @Override
    public String toString() {
        return "RecoveryExecutionResult{" +
                "transactionId='" + transactionId + '\'' +
                ", decision=" + decision +
                ", status=" + status +
                ", stateBefore=" + stateBefore +
                ", stateAfter=" + stateAfter +
                ", reason='" + reason + '\'' +
                '}';
    }
}
