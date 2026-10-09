package com.taef.core.engine;

import com.taef.core.model.ResourceReconciliationResult;
import com.taef.core.model.TransactionState;

import java.util.List;

/**
 * Reconciles resource reservations associated with a transaction based on its verified state.
 */
public interface ResourceReconciler {

    /**
     * Reconciles resource reservations for a given transaction.
     *
     * @param transactionId the identifier of the transaction
     * @param state         the current verified state of the transaction
     * @param resourceIds   the list of resource IDs associated with the transaction
     * @return the result of the reconciliation operation
     */
    ResourceReconciliationResult reconcile(String transactionId, TransactionState state, List<String> resourceIds);
}
