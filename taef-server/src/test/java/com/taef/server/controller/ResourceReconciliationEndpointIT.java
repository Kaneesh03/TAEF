package com.taef.server.controller;

import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.ReconciliationStatus;
import com.taef.core.model.ReservationStatus;
import com.taef.core.model.TransactionState;
import com.taef.server.persistence.ResourceEntity;
import com.taef.server.persistence.ResourceRepository;
import com.taef.server.persistence.ResourceReservationEntity;
import com.taef.server.persistence.ResourceReservationRepository;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionEventEntity;
import com.taef.server.persistence.TransactionEventRepository;
import com.taef.server.persistence.TransactionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ResourceReconciliationEndpointIT {

    static {
        System.setProperty("user.timezone", "UTC");
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
    }

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private TransactionCoordinator transactionCoordinator;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEventRepository transactionEventRepository;

    @Autowired
    private ResourceRepository resourceRepository;

    @Autowired
    private ResourceReservationRepository resourceReservationRepository;

    private String baseUrl() {
        return "http://localhost:" + port + "/transactions";
    }

    @Test
    @DisplayName("1. VERIFIED_SUCCESS reconciles: commits all reservations and transitions to COMPLETED")
    void testReconciliationSuccessVerifiedSuccessCommitsAndCompletes() {
        String txId = transactionCoordinator.createTransaction("ORDER-REC-01", List.of("RES-PAY-1", "RES-INV-1"));
        UUID uuid = UUID.fromString(txId);

        // Verify initial reservation state
        List<ResourceReservationEntity> reservations = resourceReservationRepository.findByTransactionId(uuid);
        assertThat(reservations).hasSize(2);
        assertThat(reservations).allMatch(r -> r.getStatus().equals(ReservationStatus.RESERVED.name()));

        // Advance to VERIFIED_SUCCESS
        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Starting");
        transactionCoordinator.transitionTo(txId, TransactionState.VERIFIED_SUCCESS, "Decision commit");

        // Trigger reconciliation
        ResponseEntity<TransactionController.ReconciliationResponse> response = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/reconcile",
                null,
                TransactionController.ReconciliationResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().transactionId()).isEqualTo(txId);
        assertThat(response.getBody().status()).isEqualTo(ReconciliationStatus.RECONCILED);
        assertThat(response.getBody().stateBefore()).isEqualTo(TransactionState.VERIFIED_SUCCESS);
        assertThat(response.getBody().stateAfter()).isEqualTo(TransactionState.COMPLETED);
        assertThat(response.getBody().reservationsProcessed()).isEqualTo(2);

        // Verify DB transaction state
        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.COMPLETED);

        // Verify DB reservations updated to COMMITTED
        List<ResourceReservationEntity> updatedReservations = resourceReservationRepository.findByTransactionId(uuid);
        assertThat(updatedReservations).hasSize(2);
        assertThat(updatedReservations).allMatch(r -> r.getStatus().equals(ReservationStatus.COMMITTED.name()));

        // Verify resources status
        ResourceEntity resPay = resourceRepository.findById("RES-PAY-1").orElseThrow();
        assertThat(resPay.getStatus()).isEqualTo("AVAILABLE");

        // Verify event logged
        List<TransactionEventEntity> events = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid);
        assertThat(events).extracting(TransactionEventEntity::getToState)
                .contains(TransactionState.COMPLETED);
    }

    @Test
    @DisplayName("2. VERIFIED_FAILURE reconciles: releases all reservations and transitions to COMPENSATED")
    void testReconciliationSuccessVerifiedFailureReleasesAndCompensates() {
        String txId = transactionCoordinator.createTransaction("ORDER-REC-02", List.of("RES-PAY-2", "RES-INV-2"));
        UUID uuid = UUID.fromString(txId);

        // Advance to VERIFIED_FAILURE
        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Starting");
        transactionCoordinator.transitionTo(txId, TransactionState.VERIFIED_FAILURE, "Decision abort");

        ResponseEntity<TransactionController.ReconciliationResponse> response = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/reconcile",
                null,
                TransactionController.ReconciliationResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(ReconciliationStatus.RECONCILED);
        assertThat(response.getBody().stateBefore()).isEqualTo(TransactionState.VERIFIED_FAILURE);
        assertThat(response.getBody().stateAfter()).isEqualTo(TransactionState.COMPENSATED);
        assertThat(response.getBody().reservationsProcessed()).isEqualTo(2);

        // Verify DB transaction state
        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.COMPENSATED);

        // Verify DB reservations updated to RELEASED
        List<ResourceReservationEntity> updatedReservations = resourceReservationRepository.findByTransactionId(uuid);
        assertThat(updatedReservations).hasSize(2);
        assertThat(updatedReservations).allMatch(r -> r.getStatus().equals(ReservationStatus.RELEASED.name()));

        // Verify event logged
        List<TransactionEventEntity> events = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid);
        assertThat(events).extracting(TransactionEventEntity::getToState)
                .contains(TransactionState.COMPENSATED);
    }

    @Test
    @DisplayName("3. Reconciling a COMPLETED transaction is idempotent: returns ALREADY_RECONCILED and logs no extra event")
    void testReconciliationIdempotentAlreadyCompleted() {
        String txId = transactionCoordinator.createTransaction("ORDER-REC-03", List.of("RES-PAY-3"));
        UUID uuid = UUID.fromString(txId);

        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Starting");
        transactionCoordinator.transitionTo(txId, TransactionState.VERIFIED_SUCCESS, "Verified");
        transactionCoordinator.transitionTo(txId, TransactionState.COMPLETED, "Already completed");

        int eventCountBefore = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid).size();

        ResponseEntity<TransactionController.ReconciliationResponse> response = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/reconcile",
                null,
                TransactionController.ReconciliationResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(ReconciliationStatus.ALREADY_RECONCILED);
        assertThat(response.getBody().stateBefore()).isEqualTo(TransactionState.COMPLETED);
        assertThat(response.getBody().stateAfter()).isEqualTo(TransactionState.COMPLETED);
        assertThat(response.getBody().reservationsProcessed()).isEqualTo(0);

        int eventCountAfter = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid).size();
        assertThat(eventCountAfter).isEqualTo(eventCountBefore);
    }

    @Test
    @DisplayName("4. Reconciling a COMPENSATED transaction is idempotent: returns ALREADY_RECONCILED and logs no extra event")
    void testReconciliationIdempotentAlreadyCompensated() {
        String txId = transactionCoordinator.createTransaction("ORDER-REC-04", List.of("RES-PAY-4"));
        UUID uuid = UUID.fromString(txId);

        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Starting");
        transactionCoordinator.transitionTo(txId, TransactionState.VERIFIED_FAILURE, "Failed");
        transactionCoordinator.transitionTo(txId, TransactionState.COMPENSATED, "Already compensated");

        int eventCountBefore = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid).size();

        ResponseEntity<TransactionController.ReconciliationResponse> response = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/reconcile",
                null,
                TransactionController.ReconciliationResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(ReconciliationStatus.ALREADY_RECONCILED);
        assertThat(response.getBody().stateBefore()).isEqualTo(TransactionState.COMPENSATED);
        assertThat(response.getBody().stateAfter()).isEqualTo(TransactionState.COMPENSATED);
        assertThat(response.getBody().reservationsProcessed()).isEqualTo(0);

        int eventCountAfter = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid).size();
        assertThat(eventCountAfter).isEqualTo(eventCountBefore);
    }

    @Test
    @DisplayName("5. Non-reconcilable states return NOT_APPLICABLE and make no changes")
    void testReconciliationNotApplicableStates() {
        String txId = transactionCoordinator.createTransaction("ORDER-REC-05", List.of("RES-PAY-5"));
        UUID uuid = UUID.fromString(txId);

        ResponseEntity<TransactionController.ReconciliationResponse> response = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/reconcile",
                null,
                TransactionController.ReconciliationResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(ReconciliationStatus.NOT_APPLICABLE);
        assertThat(response.getBody().stateBefore()).isEqualTo(TransactionState.CREATED);
        assertThat(response.getBody().stateAfter()).isEqualTo(TransactionState.CREATED);
        assertThat(response.getBody().reservationsProcessed()).isEqualTo(0);

        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.CREATED);
    }

    @Test
    @DisplayName("6. Non-existent transaction returns 404 NOT_FOUND")
    void testReconciliationNotFound() {
        String randomId = UUID.randomUUID().toString();

        ResponseEntity<Map> response = restTemplate.postForEntity(
                baseUrl() + "/" + randomId + "/reconcile",
                null,
                Map.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("7. Empty resource list reconciles cleanly and transitions state with 0 processed")
    void testReconciliationEmptyResources() {
        String txId = transactionCoordinator.createTransaction("ORDER-REC-07", List.of());
        UUID uuid = UUID.fromString(txId);

        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Starting");
        transactionCoordinator.transitionTo(txId, TransactionState.VERIFIED_SUCCESS, "Success");

        ResponseEntity<TransactionController.ReconciliationResponse> response = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/reconcile",
                null,
                TransactionController.ReconciliationResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(ReconciliationStatus.RECONCILED);
        assertThat(response.getBody().stateBefore()).isEqualTo(TransactionState.VERIFIED_SUCCESS);
        assertThat(response.getBody().stateAfter()).isEqualTo(TransactionState.COMPLETED);
        assertThat(response.getBody().reservationsProcessed()).isEqualTo(0);

        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.COMPLETED);
    }

    @Test
    @DisplayName("8. End-to-end flow: Create tx with resources -> Transition -> Reconcile -> Verify history")
    void testReconciliationEndToEndFlow() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        // 1. Create transaction via REST API
        String createJson = """
                {
                    "orderId": "ORDER-E2E-REC",
                    "resourceIds": ["RES-HOTEL", "RES-FLIGHT"]
                }
                """;
        HttpEntity<String> createEntity = new HttpEntity<>(createJson, headers);
        ResponseEntity<TransactionController.CreateTransactionResponse> createResp = restTemplate.postForEntity(
                baseUrl(),
                createEntity,
                TransactionController.CreateTransactionResponse.class
        );
        assertThat(createResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(createResp.getBody()).isNotNull();
        String txId = createResp.getBody().transactionId();
        UUID uuid = UUID.fromString(txId);

        // Verify reservations created
        List<ResourceReservationEntity> reservations = resourceReservationRepository.findByTransactionId(uuid);
        assertThat(reservations).hasSize(2);

        // 2. Transition CREATED -> RUNNING
        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Started");

        // 3. Transition RUNNING -> VERIFIED_SUCCESS
        transactionCoordinator.transitionTo(txId, TransactionState.VERIFIED_SUCCESS, "Execution decision COMMIT");

        // 4. Reconcile
        ResponseEntity<TransactionController.ReconciliationResponse> reconcileResp = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/reconcile",
                null,
                TransactionController.ReconciliationResponse.class
        );
        assertThat(reconcileResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(reconcileResp.getBody()).isNotNull();
        assertThat(reconcileResp.getBody().status()).isEqualTo(ReconciliationStatus.RECONCILED);
        assertThat(reconcileResp.getBody().stateAfter()).isEqualTo(TransactionState.COMPLETED);
        assertThat(reconcileResp.getBody().reservationsProcessed()).isEqualTo(2);

        // 5. Query details
        ResponseEntity<TransactionController.TransactionDetailsResponse> detailsResp = restTemplate.getForEntity(
                baseUrl() + "/" + txId,
                TransactionController.TransactionDetailsResponse.class
        );
        assertThat(detailsResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(detailsResp.getBody()).isNotNull();
        assertThat(detailsResp.getBody().state()).isEqualTo(TransactionState.COMPLETED);
        assertThat(detailsResp.getBody().history()).extracting(TransactionController.HistoryItemResponse::toState)
                .contains(TransactionState.CREATED, TransactionState.RUNNING, TransactionState.VERIFIED_SUCCESS, TransactionState.COMPLETED);
    }

    @Test
    @DisplayName("9. Reconciliation retry after partial failure: only remaining RESERVED reservations are processed")
    void testReconciliationRetryProcessesOnlyReserved() {
        String txId = transactionCoordinator.createTransaction("ORDER-RETRY-PARTIAL", List.of("RES-RETRY-1", "RES-RETRY-2"));
        UUID uuid = UUID.fromString(txId);

        // Advance to VERIFIED_SUCCESS
        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Starting");
        transactionCoordinator.transitionTo(txId, TransactionState.VERIFIED_SUCCESS, "Decision commit");

        // Simulate partial success from previous attempt: RES-RETRY-1 is already COMMITTED
        ResourceReservationEntity r1 = resourceReservationRepository
                .findByResourceIdAndTransactionId("RES-RETRY-1", uuid).orElseThrow();
        r1.setStatus(ReservationStatus.COMMITTED.name());
        resourceReservationRepository.save(r1);

        // Reconcile - should only process the remaining RESERVED one (RES-RETRY-2)
        ResponseEntity<TransactionController.ReconciliationResponse> reconcileResp = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/reconcile",
                null,
                TransactionController.ReconciliationResponse.class
        );

        assertThat(reconcileResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(reconcileResp.getBody()).isNotNull();
        assertThat(reconcileResp.getBody().status()).isEqualTo(ReconciliationStatus.RECONCILED);
        assertThat(reconcileResp.getBody().stateAfter()).isEqualTo(TransactionState.COMPLETED);
        // Exactly 1 reservation processed (RES-RETRY-2), while RES-RETRY-1 was skipped
        assertThat(reconcileResp.getBody().reservationsProcessed()).isEqualTo(1);

        // In DB, both are now COMMITTED
        List<ResourceReservationEntity> updated = resourceReservationRepository.findByTransactionId(uuid);
        assertThat(updated).allMatch(r -> r.getStatus().equals(ReservationStatus.COMMITTED.name()));
    }
}
