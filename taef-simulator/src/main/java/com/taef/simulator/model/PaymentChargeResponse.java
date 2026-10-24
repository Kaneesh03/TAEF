package com.taef.simulator.model;

public record PaymentChargeResponse(
        String transactionId,
        String paymentId,
        String status,
        String message
) {
}
