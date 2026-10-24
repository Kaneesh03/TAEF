package com.taef.simulator.model;

import java.math.BigDecimal;

public record PaymentChargeRequest(
        String transactionId,
        BigDecimal amount,
        String customerEmail,
        String faultMode
) {
}
