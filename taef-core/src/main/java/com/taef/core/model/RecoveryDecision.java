package com.taef.core.model;

import java.util.Objects;

/**
 * Immutable result model produced by the TAEF Recovery Decision Engine.
 *
 * <p>Encapsulates the selected recovery recommendation, the candidate state evaluated,
 * the empirical confidence score, the applied threshold, a human-readable explanation,
 * and whether additional evidence collection is required.
 */
public final class RecoveryDecision {

    private final RecoveryDecisionType decision;
    private final ReportedState candidateState;
    private final double confidence;
    private final double appliedThreshold;
    private final String reason;
    private final boolean requiresMoreEvidence;

    public RecoveryDecision(
            RecoveryDecisionType decision,
            ReportedState candidateState,
            double confidence,
            double appliedThreshold,
            String reason,
            boolean requiresMoreEvidence) {
        this.decision = Objects.requireNonNull(decision, "decision must not be null");
        this.candidateState = candidateState;
        this.confidence = confidence;
        this.appliedThreshold = appliedThreshold;
        this.reason = Objects.requireNonNull(reason, "reason must not be null");
        this.requiresMoreEvidence = requiresMoreEvidence;
    }

    public RecoveryDecisionType getDecision() {
        return decision;
    }

    public ReportedState getCandidateState() {
        return candidateState;
    }

    public double getConfidence() {
        return confidence;
    }

    public double getAppliedThreshold() {
        return appliedThreshold;
    }

    public String getReason() {
        return reason;
    }

    public boolean isRequiresMoreEvidence() {
        return requiresMoreEvidence;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RecoveryDecision that)) return false;
        return Double.compare(that.confidence, confidence) == 0
                && Double.compare(that.appliedThreshold, appliedThreshold) == 0
                && requiresMoreEvidence == that.requiresMoreEvidence
                && decision == that.decision
                && candidateState == that.candidateState
                && Objects.equals(reason, that.reason);
    }

    @Override
    public int hashCode() {
        return Objects.hash(decision, candidateState, confidence, appliedThreshold, reason, requiresMoreEvidence);
    }

    @Override
    public String toString() {
        return "RecoveryDecision{" +
                "decision=" + decision +
                ", candidateState=" + candidateState +
                ", confidence=" + confidence +
                ", appliedThreshold=" + appliedThreshold +
                ", reason='" + reason + '\'' +
                ", requiresMoreEvidence=" + requiresMoreEvidence +
                '}';
    }
}
