package com.taef.simulator.controller;

import com.taef.simulator.model.InventoryItem;
import com.taef.simulator.model.InventoryReleaseRequest;
import com.taef.simulator.model.InventoryReserveRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Simulated Inventory Service.
 *
 * <p>Endpoints:
 * <ul>
 *   <li>GET  /inventory/{id}/status         — returns the current simulated status</li>
 *   <li>PUT  /inventory/{id}/status?value=X — manually set status to SUCCESS, FAILED, or TIMEOUT</li>
 *   <li>POST /inventory/reserve             — reserves stock with atomic decrement and fault injection</li>
 *   <li>POST /inventory/release             — releases previously reserved stock</li>
 *   <li>POST /inventory/reset               — resets stock to default levels and clears statuses</li>
 *   <li>GET  /inventory/stock               — returns current stock levels</li>
 * </ul>
 *
 * <p>Runs on port 8083 (configured via additional-ports config).
 */
@RestController
@RequestMapping("/inventory")
public class InventoryServiceSim {

    private static final String DEFAULT_STATUS = "UNKNOWN";

    private final ConcurrentHashMap<String, String> statusStore = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicInteger> stockStore = new ConcurrentHashMap<>();
    private final Object stockLock = new Object();

    public InventoryServiceSim() {
        initStock();
    }

    private void initStock() {
        stockStore.clear();
        stockStore.put("PROD-KEYBOARD", new AtomicInteger(10));
        stockStore.put("PROD-MOUSE", new AtomicInteger(10));
        stockStore.put("PROD-HEADPHONES", new AtomicInteger(10));
        stockStore.put("PROD-MONITOR", new AtomicInteger(5));
    }

    /**
     * Returns the simulated inventory status for the given ID.
     * Defaults to {@code "UNKNOWN"} if no status has been set.
     */
    @GetMapping("/{id}/status")
    public Map<String, String> getStatus(@PathVariable String id) {
        return Map.of("status", statusStore.getOrDefault(id, DEFAULT_STATUS));
    }

    /**
     * Manually sets the simulated inventory status for the given ID.
     *
     * @param id    the inventory/item identifier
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
     * Reserves inventory items for a transaction with atomic decrement and fault simulation.
     */
    @PostMapping("/reserve")
    public ResponseEntity<Map<String, Object>> reserve(@RequestBody InventoryReserveRequest request) {
        String faultMode = request.faultMode();

        if (faultMode != null && faultMode.equalsIgnoreCase("OUT_OF_STOCK")) {
            statusStore.put(request.transactionId(), "FAILED");
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "status", "FAILED",
                    "error", "Simulated out of stock"
            ));
        }

        if (faultMode != null && faultMode.equalsIgnoreCase("TIMEOUT")) {
            statusStore.put(request.transactionId(), "SUCCESS");
            return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT).body(Map.of(
                    "status", "TIMEOUT",
                    "error", "Inventory gateway timeout"
            ));
        }

        synchronized (stockLock) {
            if (request.items() != null) {
                for (InventoryItem item : request.items()) {
                    AtomicInteger current = stockStore.get(item.productId());
                    if (current == null || current.get() < item.quantity()) {
                        statusStore.put(request.transactionId(), "FAILED");
                        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                                "status", "FAILED",
                                "error", "Insufficient stock for product " + item.productId()
                        ));
                    }
                }
                for (InventoryItem item : request.items()) {
                    stockStore.get(item.productId()).addAndGet(-item.quantity());
                }
            }
            statusStore.put(request.transactionId(), "SUCCESS");
            return ResponseEntity.ok(Map.of(
                    "status", "SUCCESS",
                    "transactionId", request.transactionId()
            ));
        }
    }

    /**
     * Releases previously reserved inventory items, restoring stock quantities.
     */
    @PostMapping("/release")
    public ResponseEntity<Map<String, Object>> release(@RequestBody InventoryReleaseRequest request) {
        synchronized (stockLock) {
            if (request.items() != null) {
                for (InventoryItem item : request.items()) {
                    stockStore.computeIfAbsent(item.productId(), k -> new AtomicInteger(0))
                            .addAndGet(item.quantity());
                }
            }
            statusStore.put(request.transactionId(), "RELEASED");
            return ResponseEntity.ok(Map.of(
                    "status", "RELEASED",
                    "transactionId", request.transactionId()
            ));
        }
    }

    /**
     * Resets inventory levels to default values and clears all transaction statuses.
     */
    @PostMapping("/reset")
    public ResponseEntity<Map<String, String>> reset() {
        synchronized (stockLock) {
            initStock();
            statusStore.clear();
            return ResponseEntity.ok(Map.of("status", "RESET"));
        }
    }

    /**
     * Returns a snapshot of current stock levels across all products.
     */
    @GetMapping("/stock")
    public Map<String, Integer> getStock() {
        Map<String, Integer> snapshot = new HashMap<>();
        stockStore.forEach((k, v) -> snapshot.put(k, v.get()));
        return snapshot;
    }

    /**
     * Handles recovery actions (CONFIRM, CANCEL) dispatched by TAEF.
     */
    @PostMapping("/{id}/action")
    public ResponseEntity<?> handleRecoveryAction(
            @PathVariable String id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) Map<String, Object> body) {
        String action = body != null && body.get("action") != null
                ? body.get("action").toString().toUpperCase()
                : "CONFIRM";

        String resultStatus = "CONFIRM".equals(action) ? "COMMITTED" : "RELEASED";
        statusStore.put(id, resultStatus);

        return ResponseEntity.ok(Map.of(
                "id", id,
                "status", resultStatus,
                "action", action,
                "idempotencyKey", idempotencyKey != null ? idempotencyKey : ""
        ));
    }
}
