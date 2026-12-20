package com.taef.server.ecommerce.dto;

public record CheckoutRequest(
        String productId,
        int quantity,
        String customerEmail,
        String faultMode
) {
}

