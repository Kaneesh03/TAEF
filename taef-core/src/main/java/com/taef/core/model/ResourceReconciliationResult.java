package com.taef.core.model;

import java.util.Objects;

/**
 * Result record representing the outcome of a resource reconciliation operation.
 *
 * @param transactionId          the transaction identifier
 * @param status                 the reconciliation outcome status
 * @param reservationsProcessed number of resource reservations committed or released
 * @param message                descriptive message of the outcome
 */
public record ResourceReconciliationResult(
        String transactionId,
        ReconciliationStatus status,
        int reservationsProcessed,
        String message
) {
    public ResourceReconciliationResult {
        Objects.requireNonNull(transactionId, "transactionId must not be null");
        Objects.requireNonNull(status, "status must not be null");
    }
}
