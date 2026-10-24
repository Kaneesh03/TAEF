package com.taef.simulator.controller;

import com.taef.simulator.model.PaymentChargeRequest;
import com.taef.simulator.model.PaymentChargeResponse;
import com.taef.simulator.model.PaymentRecord;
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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simulated Payment Service.
 *
 * <p>Endpoints:
 * <ul>
 *   <li>GET  /payment/{id}/status         — returns the current simulated status</li>
 *   <li>PUT  /payment/{id}/status?value=X — manually set status to SUCCESS, FAILED, or TIMEOUT</li>
 *   <li>POST /payment/charge              — charges payment with idempotency and fault simulation</li>
 * </ul>
 *
 * <p>Runs on port 8081 (configured via application.yml).
 */
@RestController
@RequestMapping("/payment")
public class PaymentServiceSim {

    private static final String DEFAULT_STATUS = "UNKNOWN";

    private final ConcurrentHashMap<String, PaymentRecord> paymentStore = new ConcurrentHashMap<>();

    /**
     * Returns the simulated payment status for the given ID.
     * Defaults to {@code "UNKNOWN"} if no status has been set.
     */
    @GetMapping("/{id}/status")
    public Map<String, String> getStatus(@PathVariable String id) {
        PaymentRecord record = paymentStore.get(id);
        String status = (record != null && record.status() != null) ? record.status() : DEFAULT_STATUS;
        return Map.of("status", status);
    }

    /**
     * Manually sets the simulated payment status for the given ID.
     *
     * @param id    the payment/transaction identifier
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
        paymentStore.put(id, new PaymentRecord(normalized, null));
        return ResponseEntity.ok(Map.of("id", id, "status", normalized));
    }

    /**
     * Processes a payment charge with idempotency support and fault injection.
     */
    @PostMapping("/charge")
    public ResponseEntity<PaymentChargeResponse> charge(@RequestBody PaymentChargeRequest request) {
        // Idempotency guard (FIRST): Check if transactionId already exists
        PaymentRecord existing = paymentStore.get(request.transactionId());
        if (existing != null) {
            if ("FAILED".equals(existing.status())) {
                return ResponseEntity.badRequest().body(new PaymentChargeResponse(
                        request.transactionId(),
                        existing.paymentId(),
                        "DECLINED",
                        "Card declined by issuing bank (idempotent replay)"
                ));
            }
            return ResponseEntity.ok(new PaymentChargeResponse(
                    request.transactionId(),
                    existing.paymentId(),
                    existing.status(),
                    "Payment processed successfully (idempotent replay)"
            ));
        }

        String faultMode = request.faultMode();

        if (faultMode != null && faultMode.equalsIgnoreCase("DECLINED")) {
            paymentStore.put(request.transactionId(), new PaymentRecord("FAILED", null));
            return ResponseEntity.badRequest().body(new PaymentChargeResponse(
                    request.transactionId(),
                    null,
                    "DECLINED",
                    "Card declined by issuing bank"
            ));
        }

        if (faultMode != null && faultMode.equalsIgnoreCase("TIMEOUT_AFTER_COMMIT")) {
            String paymentId = "PAY-" + UUID.randomUUID();
            // ORDERING INVARIANT: First record the committed state in paymentStore BEFORE returning HTTP 504.
            // This guarantees subsequent evidence queries retrieve SUCCESS.
            paymentStore.put(request.transactionId(), new PaymentRecord("SUCCESS", paymentId));
            return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT).body(new PaymentChargeResponse(
                    request.transactionId(),
                    null,
                    "TIMEOUT",
                    "Gateway timeout after processing charge"
            ));
        }

        // Default: SUCCESS
        String paymentId = "PAY-" + UUID.randomUUID();
        paymentStore.put(request.transactionId(), new PaymentRecord("SUCCESS", paymentId));
        return ResponseEntity.ok(new PaymentChargeResponse(
                request.transactionId(),
                paymentId,
                "SUCCESS",
                "Payment processed successfully"
        ));
    }
}
