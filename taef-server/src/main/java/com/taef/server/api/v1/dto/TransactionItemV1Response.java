package com.taef.server.api.v1.dto;

import com.taef.core.model.TransactionState;

import java.time.Instant;

/**
 * Summary representation of an individual transaction for dashboard listings.
 */
public record TransactionItemV1Response(
        String transactionId,
        String orderId,
        String appId,
        TransactionState currentState,
        int retryCount,
        Instant nextRetryAt,
        Instant createdAt,
        Instant updatedAt,
        String recoveryStatus
) {}

