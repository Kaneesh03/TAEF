package com.taef.simulator.controller;

import com.taef.simulator.model.OrderCreateRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simulated Order Service.
 *
 * <p>Endpoints:
 * <ul>
 *   <li>GET  /order/{id}/status         — returns the current simulated status</li>
 *   <li>PUT  /order/{id}/status?value=X — manually set status to SUCCESS, FAILED, or TIMEOUT</li>
 *   <li>POST /order/create              — creates order with fault simulation</li>
 * </ul>
 *
 * <p>Runs on port 8082 (configured via additional-ports config).
 */
@RestController
@RequestMapping("/order")
public class OrderServiceSim {

    private static final String DEFAULT_STATUS = "UNKNOWN";

    private final ConcurrentHashMap<String, String> statusStore = new ConcurrentHashMap<>();

    /**
     * Returns the simulated order status for the given ID.
     * Defaults to {@code "UNKNOWN"} if no status has been set.
     */
    @GetMapping("/{id}/status")
    public Map<String, String> getStatus(@PathVariable String id) {
        return Map.of("status", statusStore.getOrDefault(id, DEFAULT_STATUS));
    }

    /**
     * Manually sets the simulated order status for the given ID.
     *
     * @param id    the order identifier
     * @param value one of {@code SUCCESS}, {@code FAILED}, or {@code TIMEOUT}
     */
    @PutMapping("/{id}/status")
    public ResponseEntity<Map<String, String>> setStatus(
            @PathVariable String id,
            @RequestParam String value) {
        String normalized = value.toUpperCase();
        if (!normalized.equals("SUCCESS") && !normalized.equals("FAILED") && !normalized.equals("TIMEOUT")) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "value must be one of SUCCESS, FAILED, TIMEOUT"));
        }
        statusStore.put(id, normalized);
        return ResponseEntity.ok(Map.of("id", id, "status", normalized));
    }

    /**
     * Creates an order with simulated faults.
     */
    @PostMapping("/create")
    public ResponseEntity<Map<String, Object>> create(@RequestBody OrderCreateRequest request) {
        String faultMode = request.faultMode();

        if (faultMode != null && faultMode.equalsIgnoreCase("TIMEOUT")) {
            statusStore.put(request.transactionId(), "SUCCESS");
            return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT).body(Map.of(
                    "status", "TIMEOUT",
                    "error", "Order service gateway timeout"
            ));
        }

        if (faultMode != null && faultMode.equalsIgnoreCase("FAILED")) {
            statusStore.put(request.transactionId(), "FAILED");
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "FAILED",
                    "error", "Order creation failed"
            ));
        }

        statusStore.put(request.transactionId(), "SUCCESS");
        return ResponseEntity.ok(Map.of(
                "orderId", request.orderId(),
                "transactionId", request.transactionId(),
                "status", "CREATED"
        ));
    }
}
