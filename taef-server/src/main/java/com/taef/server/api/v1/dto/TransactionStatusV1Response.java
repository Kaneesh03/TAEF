package com.taef.server.api.v1.dto;

import com.taef.core.model.TransactionState;

import java.time.Instant;

public record TransactionStatusV1Response(
        String transactionId,
        String externalReferenceId,
        String appId,
        TransactionState status,
        int retryCount,
        Instant createdAt,
        Instant updatedAt,
        Instant nextRetryAt
) {}
