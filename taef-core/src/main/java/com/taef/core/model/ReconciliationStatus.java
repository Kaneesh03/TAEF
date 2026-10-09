package com.taef.core.model;

/**
 * Outcome status of a resource reconciliation attempt.
 */
public enum ReconciliationStatus {
    RECONCILED,
    ALREADY_RECONCILED,
    FAILED,
    NOT_APPLICABLE
}
