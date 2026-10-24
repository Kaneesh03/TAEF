package com.taef.simulator.model;

import java.math.BigDecimal;

public record OrderCreateRequest(
        String transactionId,
        String orderId,
        String customerEmail,
        BigDecimal totalAmount,
        String faultMode
) {
}
