package com.taef.core.engine;

import com.taef.core.model.ReconciliationStatus;
import com.taef.core.model.ResourceReconciliationResult;
import com.taef.core.model.TransactionState;

import java.util.List;
import java.util.Objects;

/**
 * Standard implementation of {@link ResourceReconciler}.
 *
 * <p>Reconciles local resource reservations:
 * <ul>
 *     <li>{@code VERIFIED_SUCCESS}: commits all reservations via {@link ResourceManager#commit(String, String)}</li>
 *     <li>{@code VERIFIED_FAILURE}: releases all reservations via {@link ResourceManager#release(String, String)}</li>
 *     <li>{@code COMPLETED} / {@code COMPENSATED}: returns {@link ReconciliationStatus#ALREADY_RECONCILED}</li>
 *     <li>Other states: returns {@link ReconciliationStatus#NOT_APPLICABLE}</li>
 * </ul>
 */
public class StandardResourceReconciler implements ResourceReconciler {

    private final ResourceManager resourceManager;

    public StandardResourceReconciler(ResourceManager resourceManager) {
        this.resourceManager = Objects.requireNonNull(resourceManager, "resourceManager must not be null");
    }

    @Override
    public ResourceReconciliationResult reconcile(String transactionId, TransactionState state, List<String> resourceIds) {
        Objects.requireNonNull(transactionId, "transactionId must not be null");
        Objects.requireNonNull(state, "state must not be null");

        if (state == TransactionState.COMPLETED || state == TransactionState.COMPENSATED) {
            return new ResourceReconciliationResult(
                    transactionId,
                    ReconciliationStatus.ALREADY_RECONCILED,
                    0,
                    "Transaction already reconciled in terminal state: " + state
            );
        }

        if (state != TransactionState.VERIFIED_SUCCESS && state != TransactionState.VERIFIED_FAILURE) {
            return new ResourceReconciliationResult(
                    transactionId,
                    ReconciliationStatus.NOT_APPLICABLE,
                    0,
                    "Transaction state " + state + " is not ready for reconciliation"
            );
        }

        if (resourceIds == null || resourceIds.isEmpty()) {
            String action = (state == TransactionState.VERIFIED_SUCCESS) ? "commit" : "release";
            return new ResourceReconciliationResult(
                    transactionId,
                    ReconciliationStatus.RECONCILED,
                    0,
                    "No resource reservations to " + action
            );
        }

        int processed = 0;
        if (state == TransactionState.VERIFIED_SUCCESS) {
            for (String resourceId : resourceIds) {
                try {
                    resourceManager.commit(resourceId, transactionId);
                    processed++;
                } catch (Exception e) {
                    return new ResourceReconciliationResult(
                            transactionId,
                            ReconciliationStatus.FAILED,
                            processed,
                            "Failed to commit resource reservation for " + resourceId + ": " + e.getMessage()
                    );
                }
            }
            return new ResourceReconciliationResult(
                    transactionId,
                    ReconciliationStatus.RECONCILED,
                    processed,
                    "Successfully committed " + processed + " resource reservations"
            );
        } else {
            for (String resourceId : resourceIds) {
                try {
                    resourceManager.release(resourceId, transactionId);
                    processed++;
                } catch (Exception e) {
                    return new ResourceReconciliationResult(
                            transactionId,
                            ReconciliationStatus.FAILED,
                            processed,
                            "Failed to release resource reservation for " + resourceId + ": " + e.getMessage()
                    );
                }
            }
            return new ResourceReconciliationResult(
                    transactionId,
                    ReconciliationStatus.RECONCILED,
                    processed,
                    "Successfully released " + processed + " resource reservations"
            );
        }
    }
}
