package com.taef.server.api.v1.dto;

import com.taef.core.model.TransactionState;

public record ReportAmbiguousV1Response(
        String transactionId,
        TransactionState status,
        boolean recoveryScheduled,
        String message
) {}
