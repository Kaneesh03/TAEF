package com.taef.core.model;

/**
 * Enumerates the possible recovery decisions produced by the TAEF Recovery Decision Engine.
 *
 * <p>Phase 4 decisions:
 * <ul>
 *   <li>{@link #VERIFY_SUCCESS} &mdash; Strong empirical evidence indicates the transaction succeeded.
 *       Recommends advancing to {@code VERIFIED_SUCCESS}.</li>
 *   <li>{@link #VERIFY_FAILURE} &mdash; Strong empirical evidence indicates the transaction failed.
 *       Recommends advancing to {@code VERIFIED_FAILURE}.</li>
 *   <li>{@link #WAIT} &mdash; Moderate confidence or insufficient evidence; uncertainty is between
 *       thresholds. Recommends waiting and recollecting evidence before deciding.</li>
 *   <li>{@link #MANUAL_ESCALATION} &mdash; Ambiguous evidence, heavy conflict, or indeterminate
 *       outcome where confidence is below the minimum threshold. Requires operator intervention.</li>
 * </ul>
 */
public enum RecoveryDecisionType {
    VERIFY_SUCCESS,
    VERIFY_FAILURE,
    WAIT,
    MANUAL_ESCALATION
}
