package com.taef.server.ecommerce.controller;

import com.taef.server.ecommerce.dto.CheckoutRequest;
import com.taef.server.ecommerce.dto.CheckoutResponse;
import com.taef.server.ecommerce.service.CheckoutCoordinatorService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoint for customer checkout, illustrating client application integration with TAEF.
 */
@RestController
@RequestMapping("/api/checkout")
public class CheckoutController {

    private final CheckoutCoordinatorService checkoutService;

    public CheckoutController(CheckoutCoordinatorService checkoutService) {
        this.checkoutService = checkoutService;
    }

    @PostMapping
    public ResponseEntity<CheckoutResponse> checkout(@RequestBody CheckoutRequest request) {
        CheckoutResponse response = checkoutService.processCheckout(request);
        return ResponseEntity.ok(response);
    }
}

