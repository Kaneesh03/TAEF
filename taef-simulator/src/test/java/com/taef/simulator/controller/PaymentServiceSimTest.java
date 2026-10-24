package com.taef.simulator.controller;

import com.taef.simulator.model.PaymentChargeRequest;
import com.taef.simulator.model.PaymentChargeResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentServiceSimTest {

    private PaymentServiceSim paymentServiceSim;

    @BeforeEach
    void setUp() {
        paymentServiceSim = new PaymentServiceSim();
    }

    @Test
    @DisplayName("POST /payment/charge normal execution returns 200 OK with paymentId and updates status to SUCCESS")
    void charge_normal_returnsSuccess() {
        String txId = UUID.randomUUID().toString();
        PaymentChargeRequest request = new PaymentChargeRequest(txId, new BigDecimal("89.99"), "alice@example.com", "NONE");

        ResponseEntity<PaymentChargeResponse> response = paymentServiceSim.charge(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().transactionId()).isEqualTo(txId);
        assertThat(response.getBody().paymentId()).startsWith("PAY-");
        assertThat(response.getBody().status()).isEqualTo("SUCCESS");

        Map<String, String> statusMap = paymentServiceSim.getStatus(txId);
        assertThat(statusMap.get("status")).isEqualTo("SUCCESS");
    }

    @Test
    @DisplayName("POST /payment/charge with DECLINED fault mode returns 400 BAD_REQUEST and updates status to FAILED")
    void charge_declined_returns400AndStatusFailed() {
        String txId = UUID.randomUUID().toString();
        PaymentChargeRequest request = new PaymentChargeRequest(txId, new BigDecimal("89.99"), "alice@example.com", "DECLINED");

        ResponseEntity<PaymentChargeResponse> response = paymentServiceSim.charge(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo("DECLINED");

        Map<String, String> statusMap = paymentServiceSim.getStatus(txId);
        assertThat(statusMap.get("status")).isEqualTo("FAILED");
    }

    @Test
    @DisplayName("POST /payment/charge with TIMEOUT_AFTER_COMMIT returns 504 but persists SUCCESS status beforehand")
    void charge_timeoutAfterCommit_persistsSuccessBeforeReturning504() {
        String txId = UUID.randomUUID().toString();
        PaymentChargeRequest request = new PaymentChargeRequest(txId, new BigDecimal("89.99"), "alice@example.com", "TIMEOUT_AFTER_COMMIT");

        ResponseEntity<PaymentChargeResponse> response = paymentServiceSim.charge(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo("TIMEOUT");

        // Critically, evidence query immediately following the timeout MUST see the internal commit
        Map<String, String> statusMap = paymentServiceSim.getStatus(txId);
        assertThat(statusMap.get("status")).isEqualTo("SUCCESS");
    }

    @Test
    @DisplayName("POST /payment/charge with duplicate transactionId returns identical response without re-processing")
    void charge_duplicateTransactionId_idempotentReplay() {
        String txId = UUID.randomUUID().toString();
        PaymentChargeRequest request = new PaymentChargeRequest(txId, new BigDecimal("89.99"), "alice@example.com", "NONE");

        ResponseEntity<PaymentChargeResponse> firstResponse = paymentServiceSim.charge(request);
        ResponseEntity<PaymentChargeResponse> secondResponse = paymentServiceSim.charge(request);

        assertThat(firstResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(secondResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(secondResponse.getBody()).isNotNull();
        assertThat(secondResponse.getBody().paymentId()).isEqualTo(firstResponse.getBody().paymentId());
        assertThat(secondResponse.getBody().status()).isEqualTo(firstResponse.getBody().status());
        assertThat(secondResponse.getBody().message()).contains("idempotent replay");
    }

    @Test
    @DisplayName("POST /payment/charge duplicate on DECLINED transaction replays 400 response idempotently")
    void charge_duplicateDeclinedTransaction_idempotentReplay() {
        String txId = UUID.randomUUID().toString();
        PaymentChargeRequest request = new PaymentChargeRequest(txId, new BigDecimal("89.99"), "alice@example.com", "DECLINED");

        ResponseEntity<PaymentChargeResponse> firstResponse = paymentServiceSim.charge(request);
        ResponseEntity<PaymentChargeResponse> secondResponse = paymentServiceSim.charge(request);

        assertThat(firstResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(secondResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(secondResponse.getBody()).isNotNull();
        assertThat(secondResponse.getBody().status()).isEqualTo("DECLINED");
    }

    @Test
    @DisplayName("Legacy GET /payment/{id}/status returns UNKNOWN for unset id")
    void legacy_getStatus_unset_returnsUnknown() {
        Map<String, String> statusMap = paymentServiceSim.getStatus("non-existent-tx");
        assertThat(statusMap.get("status")).isEqualTo("UNKNOWN");
    }

    @Test
    @DisplayName("Legacy PUT /payment/{id}/status sets status and GET retrieves it")
    void legacy_setStatus_roundTrip() {
        String id = "legacy-tx-1";
        ResponseEntity<Map<String, String>> putResponse = paymentServiceSim.setStatus(id, "SUCCESS");

        assertThat(putResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(putResponse.getBody()).containsEntry("status", "SUCCESS");

        Map<String, String> getResponse = paymentServiceSim.getStatus(id);
        assertThat(getResponse).containsEntry("status", "SUCCESS");
    }

    @Test
    @DisplayName("Legacy PUT /payment/{id}/status rejects invalid status values with 400")
    void legacy_setStatus_invalidValue_returns400() {
        ResponseEntity<Map<String, String>> response = paymentServiceSim.setStatus("tx-1", "INVALID_STATUS");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).containsKey("error");
    }

    @Test
    @DisplayName("Legacy GET/PUT operates independently of POST charge operations")
    void legacy_and_charge_independence() {
        String legacyId = "tx-legacy";
        paymentServiceSim.setStatus(legacyId, "TIMEOUT");

        String chargeId = "tx-charge";
        PaymentChargeRequest request = new PaymentChargeRequest(chargeId, new BigDecimal("10.00"), "test@example.com", "NONE");
        paymentServiceSim.charge(request);

        assertThat(paymentServiceSim.getStatus(legacyId).get("status")).isEqualTo("TIMEOUT");
        assertThat(paymentServiceSim.getStatus(chargeId).get("status")).isEqualTo("SUCCESS");
    }
}
