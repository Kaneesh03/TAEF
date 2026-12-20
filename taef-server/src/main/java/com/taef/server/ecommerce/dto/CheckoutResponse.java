package com.taef.server.ecommerce.dto;

public record CheckoutResponse(
        String orderId,
        String transactionId,
        String orderStatus,
        String taefState,
        String message
) {
}

