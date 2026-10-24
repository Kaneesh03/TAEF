package com.taef.simulator.controller;

import com.taef.simulator.model.InventoryItem;
import com.taef.simulator.model.InventoryReleaseRequest;
import com.taef.simulator.model.InventoryReserveRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class InventoryServiceSimTest {

    private InventoryServiceSim inventoryServiceSim;

    @BeforeEach
    void setUp() {
        inventoryServiceSim = new InventoryServiceSim();
    }

    @Test
    @DisplayName("POST /inventory/reserve normal execution decrements stock and sets status to SUCCESS")
    void reserve_normal_decrementsStockAndSucceeds() {
        String txId = UUID.randomUUID().toString();
        InventoryReserveRequest request = new InventoryReserveRequest(
                txId,
                List.of(new InventoryItem("PROD-KEYBOARD", 2)),
                "NONE"
        );

        ResponseEntity<Map<String, Object>> response = inventoryServiceSim.reserve(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("status", "SUCCESS");
        assertThat(inventoryServiceSim.getStatus(txId)).containsEntry("status", "SUCCESS");
        assertThat(inventoryServiceSim.getStock().get("PROD-KEYBOARD")).isEqualTo(8);
    }

    @Test
    @DisplayName("POST /inventory/reserve when stock is insufficient returns 409 CONFLICT and sets status to FAILED")
    void reserve_insufficientStock_returns409AndFails() {
        String txId = UUID.randomUUID().toString();
        // PROD-MONITOR initially has 5 units; request 6
        InventoryReserveRequest request = new InventoryReserveRequest(
                txId,
                List.of(new InventoryItem("PROD-MONITOR", 6)),
                "NONE"
        );

        ResponseEntity<Map<String, Object>> response = inventoryServiceSim.reserve(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).containsEntry("status", "FAILED");
        assertThat(inventoryServiceSim.getStatus(txId)).containsEntry("status", "FAILED");
        // Stock must remain unchanged
        assertThat(inventoryServiceSim.getStock().get("PROD-MONITOR")).isEqualTo(5);
    }

    @Test
    @DisplayName("POST /inventory/reserve with OUT_OF_STOCK fault mode returns 409 CONFLICT regardless of stock")
    void reserve_outOfStockFaultMode_returns409() {
        String txId = UUID.randomUUID().toString();
        InventoryReserveRequest request = new InventoryReserveRequest(
                txId,
                List.of(new InventoryItem("PROD-KEYBOARD", 1)),
                "OUT_OF_STOCK"
        );

        ResponseEntity<Map<String, Object>> response = inventoryServiceSim.reserve(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(inventoryServiceSim.getStatus(txId)).containsEntry("status", "FAILED");
        assertThat(inventoryServiceSim.getStock().get("PROD-KEYBOARD")).isEqualTo(10);
    }

    @Test
    @DisplayName("POST /inventory/reserve with TIMEOUT fault mode returns 504 GATEWAY_TIMEOUT with status SUCCESS")
    void reserve_timeoutFaultMode_returns504() {
        String txId = UUID.randomUUID().toString();
        InventoryReserveRequest request = new InventoryReserveRequest(
                txId,
                List.of(new InventoryItem("PROD-KEYBOARD", 1)),
                "TIMEOUT"
        );

        ResponseEntity<Map<String, Object>> response = inventoryServiceSim.reserve(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(inventoryServiceSim.getStatus(txId)).containsEntry("status", "SUCCESS");
    }

    @Test
    @DisplayName("POST /inventory/release restores stock and updates status to RELEASED")
    void release_restoresStockAndSetsStatusReleased() {
        String txId = UUID.randomUUID().toString();
        // First reserve 3 keyboards
        inventoryServiceSim.reserve(new InventoryReserveRequest(
                txId,
                List.of(new InventoryItem("PROD-KEYBOARD", 3)),
                "NONE"
        ));
        assertThat(inventoryServiceSim.getStock().get("PROD-KEYBOARD")).isEqualTo(7);

        // Now release those 3 keyboards
        ResponseEntity<Map<String, Object>> response = inventoryServiceSim.release(new InventoryReleaseRequest(
                txId,
                List.of(new InventoryItem("PROD-KEYBOARD", 3))
        ));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("status", "RELEASED");
        assertThat(inventoryServiceSim.getStatus(txId)).containsEntry("status", "RELEASED");
        assertThat(inventoryServiceSim.getStock().get("PROD-KEYBOARD")).isEqualTo(10);
    }

    @Test
    @DisplayName("Concurrent reservation contention: only 1 unit available, exactly one succeeds and stock reaches 0")
    void reserve_concurrentContention_exactlyOneSucceeds() throws Exception {
        // Reserve 9 keyboards so only 1 remains out of 10
        inventoryServiceSim.reserve(new InventoryReserveRequest(
                "setup-tx",
                List.of(new InventoryItem("PROD-KEYBOARD", 9)),
                "NONE"
        ));
        assertThat(inventoryServiceSim.getStock().get("PROD-KEYBOARD")).isEqualTo(1);

        int threads = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch startLatch = new CountDownLatch(1);

        String tx1 = "tx-concurrent-1";
        String tx2 = "tx-concurrent-2";

        Future<ResponseEntity<Map<String, Object>>> f1 = executor.submit(() -> {
            startLatch.await();
            return inventoryServiceSim.reserve(new InventoryReserveRequest(
                    tx1,
                    List.of(new InventoryItem("PROD-KEYBOARD", 1)),
                    "NONE"
            ));
        });

        Future<ResponseEntity<Map<String, Object>>> f2 = executor.submit(() -> {
            startLatch.await();
            return inventoryServiceSim.reserve(new InventoryReserveRequest(
                    tx2,
                    List.of(new InventoryItem("PROD-KEYBOARD", 1)),
                    "NONE"
            ));
        });

        startLatch.countDown();
        ResponseEntity<Map<String, Object>> r1 = f1.get(5, TimeUnit.SECONDS);
        ResponseEntity<Map<String, Object>> r2 = f2.get(5, TimeUnit.SECONDS);
        executor.shutdown();

        int okCount = (r1.getStatusCode() == HttpStatus.OK ? 1 : 0) + (r2.getStatusCode() == HttpStatus.OK ? 1 : 0);
        int conflictCount = (r1.getStatusCode() == HttpStatus.CONFLICT ? 1 : 0) + (r2.getStatusCode() == HttpStatus.CONFLICT ? 1 : 0);

        assertThat(okCount).isEqualTo(1);
        assertThat(conflictCount).isEqualTo(1);
        assertThat(inventoryServiceSim.getStock().get("PROD-KEYBOARD")).isEqualTo(0);
    }

    @Test
    @DisplayName("POST /inventory/reset resets stock to defaults and clears status store")
    void reset_clearsStateAndResetsStock() {
        String txId = "tx-reset-test";
        inventoryServiceSim.reserve(new InventoryReserveRequest(
                txId,
                List.of(new InventoryItem("PROD-KEYBOARD", 5)),
                "NONE"
        ));
        assertThat(inventoryServiceSim.getStock().get("PROD-KEYBOARD")).isEqualTo(5);
        assertThat(inventoryServiceSim.getStatus(txId)).containsEntry("status", "SUCCESS");

        ResponseEntity<Map<String, String>> resetResponse = inventoryServiceSim.reset();

        assertThat(resetResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(inventoryServiceSim.getStock().get("PROD-KEYBOARD")).isEqualTo(10);
        assertThat(inventoryServiceSim.getStatus(txId)).containsEntry("status", "UNKNOWN");
    }

    @Test
    @DisplayName("Legacy GET /inventory/{id}/status returns UNKNOWN for unset id")
    void legacy_getStatus_unset_returnsUnknown() {
        Map<String, String> statusMap = inventoryServiceSim.getStatus("non-existent-tx");
        assertThat(statusMap.get("status")).isEqualTo("UNKNOWN");
    }

    @Test
    @DisplayName("Legacy PUT /inventory/{id}/status sets status and GET retrieves it")
    void legacy_setStatus_roundTrip() {
        String id = "legacy-inv-1";
        ResponseEntity<Map<String, String>> putResponse = inventoryServiceSim.setStatus(id, "SUCCESS");

        assertThat(putResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(putResponse.getBody()).containsEntry("status", "SUCCESS");

        Map<String, String> getResponse = inventoryServiceSim.getStatus(id);
        assertThat(getResponse).containsEntry("status", "SUCCESS");
    }

    @Test
    @DisplayName("Legacy PUT /inventory/{id}/status rejects invalid status values with 400")
    void legacy_setStatus_invalidValue_returns400() {
        ResponseEntity<Map<String, String>> response = inventoryServiceSim.setStatus("tx-1", "INVALID_STATUS");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).containsKey("error");
    }
}
