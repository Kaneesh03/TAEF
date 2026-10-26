package com.taef.server.api.v1.dto;

import com.taef.core.model.TransactionState;

import java.time.Instant;

public record CreateTransactionV1Response(
        String transactionId,
        String externalReferenceId,
        TransactionState status,
        Instant createdAt
) {}
