package com.taef.simulator.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simulated Inventory Service.
 *
 * <p>Endpoints:
 * <ul>
 *   <li>GET  /inventory/{id}/status         — returns the current simulated status</li>
 *   <li>PUT  /inventory/{id}/status?value=X — manually set status to SUCCESS, FAILED, or TIMEOUT</li>
 * </ul>
 *
 * <p>Runs on port 8083 (configured via additional-ports config).
 */
@RestController
@RequestMapping("/inventory")
public class InventoryServiceSim {

    private static final String DEFAULT_STATUS = "UNKNOWN";

    private final ConcurrentHashMap<String, String> statusStore = new ConcurrentHashMap<>();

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
}
