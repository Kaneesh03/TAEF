package com.taef.simulator.controller;

import com.taef.simulator.model.OrderCreateRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OrderServiceSimTest {

    private OrderServiceSim orderServiceSim;

    @BeforeEach
    void setUp() {
        orderServiceSim = new OrderServiceSim();
    }

    @Test
    @DisplayName("POST /order/create normal execution returns 200 OK and sets status to SUCCESS")
    void create_normal_succeeds() {
        String txId = UUID.randomUUID().toString();
        OrderCreateRequest request = new OrderCreateRequest(
                txId,
                "ORDER-100",
                "bob@example.com",
                new BigDecimal("139.98"),
                "NONE"
        );

        ResponseEntity<Map<String, Object>> response = orderServiceSim.create(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("status", "CREATED");
        assertThat(response.getBody()).containsEntry("orderId", "ORDER-100");
        assertThat(orderServiceSim.getStatus(txId)).containsEntry("status", "SUCCESS");
    }

    @Test
    @DisplayName("POST /order/create with TIMEOUT fault mode returns 504 and sets status to SUCCESS")
    void create_timeoutFaultMode_returns504AndSetsSuccess() {
        String txId = UUID.randomUUID().toString();
        OrderCreateRequest request = new OrderCreateRequest(
                txId,
                "ORDER-101",
                "bob@example.com",
                new BigDecimal("139.98"),
                "TIMEOUT"
        );

        ResponseEntity<Map<String, Object>> response = orderServiceSim.create(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(orderServiceSim.getStatus(txId)).containsEntry("status", "SUCCESS");
    }

    @Test
    @DisplayName("POST /order/create with FAILED fault mode returns 400 and sets status to FAILED")
    void create_failedFaultMode_returns400AndSetsFailed() {
        String txId = UUID.randomUUID().toString();
        OrderCreateRequest request = new OrderCreateRequest(
                txId,
                "ORDER-102",
                "bob@example.com",
                new BigDecimal("139.98"),
                "FAILED"
        );

        ResponseEntity<Map<String, Object>> response = orderServiceSim.create(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(orderServiceSim.getStatus(txId)).containsEntry("status", "FAILED");
    }

    @Test
    @DisplayName("Legacy GET /order/{id}/status returns UNKNOWN for unset id")
    void legacy_getStatus_unset_returnsUnknown() {
        Map<String, String> statusMap = orderServiceSim.getStatus("non-existent-order");
        assertThat(statusMap.get("status")).isEqualTo("UNKNOWN");
    }

    @Test
    @DisplayName("Legacy PUT /order/{id}/status sets status and GET retrieves it")
    void legacy_setStatus_roundTrip() {
        String id = "legacy-ord-1";
        ResponseEntity<Map<String, String>> putResponse = orderServiceSim.setStatus(id, "SUCCESS");

        assertThat(putResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(putResponse.getBody()).containsEntry("status", "SUCCESS");

        Map<String, String> getResponse = orderServiceSim.getStatus(id);
        assertThat(getResponse).containsEntry("status", "SUCCESS");
    }

    @Test
    @DisplayName("Legacy PUT /order/{id}/status rejects invalid status values with 400")
    void legacy_setStatus_invalidValue_returns400() {
        ResponseEntity<Map<String, String>> response = orderServiceSim.setStatus("ord-1", "INVALID_STATUS");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).containsKey("error");
    }
}
