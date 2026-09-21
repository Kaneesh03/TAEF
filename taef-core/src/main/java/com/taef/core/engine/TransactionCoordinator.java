package com.taef.core.engine;

import com.taef.core.model.TransactionState;

import java.util.List;

public interface TransactionCoordinator {

    String createTransaction(String orderId, List<String> resourceIds);

    void transitionTo(String transactionId, TransactionState newState, String reason);

    TransactionState getState(String transactionId);
}
