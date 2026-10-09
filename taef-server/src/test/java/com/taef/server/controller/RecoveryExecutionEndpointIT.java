package com.taef.server.controller;

import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.RecoveryDecisionType;
import com.taef.core.model.RecoveryExecutionStatus;
import com.taef.core.model.ReportedState;
import com.taef.core.model.TransactionState;
import com.taef.server.persistence.EvidenceEntity;
import com.taef.server.persistence.EvidenceRepository;
import com.taef.server.persistence.EvidenceSourceEntity;
import com.taef.server.persistence.EvidenceSourceRepository;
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

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class RecoveryExecutionEndpointIT {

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
    private EvidenceRepository evidenceRepository;

    @Autowired
    private EvidenceSourceRepository evidenceSourceRepository;

    @Autowired
    private com.taef.server.persistence.ResourceReservationRepository resourceReservationRepository;

    @Autowired
    private com.taef.server.persistence.ResourceRepository resourceRepository;

    @org.junit.jupiter.api.BeforeEach
    void cleanUp() {
        resourceReservationRepository.deleteAll();
        resourceRepository.deleteAll();
    }

    private String baseUrl() {
        return "http://localhost:" + port + "/transactions";
    }

    @Test
    @DisplayName("1. POST /transactions/{id}/recovery/execute for nonexistent transaction returns 404")
    void testExecuteRecovery_nonExistentTransaction_returns404() {
        String nonExistentId = UUID.randomUUID().toString();

        ResponseEntity<String> response = restTemplate.postForEntity(
                baseUrl() + "/" + nonExistentId + "/recovery/execute",
                null,
                String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("2. POST /transactions/{id}/recovery/execute with strong SUCCESS transitions IN_DOUBT to VERIFIED_SUCCESS")
    void testExecuteRecovery_strongSuccess_transitionsToVerifiedSuccess() {
        String txId = transactionCoordinator.createTransaction("ORDER-EXEC-01", List.of("PAYMENT", "ORDER"));
        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Started");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Timeout occurred");

        UUID uuid = UUID.fromString(txId);
        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity("ORDER", 0.90, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.SUCCESS, 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "ORDER", ReportedState.SUCCESS, 0.90, Instant.now()));

        ResponseEntity<TransactionController.RecoveryExecutionResponse> response = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/recovery/execute",
                null,
                TransactionController.RecoveryExecutionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().transactionId()).isEqualTo(txId);
        assertThat(response.getBody().decision()).isEqualTo(RecoveryDecisionType.VERIFY_SUCCESS);
        assertThat(response.getBody().status()).isEqualTo(RecoveryExecutionStatus.APPLIED);
        assertThat(response.getBody().applied()).isTrue();
        assertThat(response.getBody().idempotent()).isFalse();
        assertThat(response.getBody().stateBefore()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(response.getBody().stateAfter()).isEqualTo(TransactionState.VERIFIED_SUCCESS);

        // Verify database state
        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.VERIFIED_SUCCESS);

        // Verify audit event persisted
        List<TransactionEventEntity> events = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid);
        assertThat(events).anyMatch(e -> e.getFromState() == TransactionState.IN_DOUBT && e.getToState() == TransactionState.VERIFIED_SUCCESS);
    }

    @Test
    @DisplayName("3. POST /transactions/{id}/recovery/execute with strong FAILED transitions IN_DOUBT to VERIFIED_FAILURE")
    void testExecuteRecovery_strongFailed_transitionsToVerifiedFailure() {
        String txId = transactionCoordinator.createTransaction("ORDER-EXEC-02", List.of("PAYMENT", "INVENTORY"));
        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Started");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Timeout occurred");

        UUID uuid = UUID.fromString(txId);
        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity("INVENTORY", 0.85, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.FAILED, 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "INVENTORY", ReportedState.FAILED, 0.85, Instant.now()));

        ResponseEntity<TransactionController.RecoveryExecutionResponse> response = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/recovery/execute",
                null,
                TransactionController.RecoveryExecutionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().decision()).isEqualTo(RecoveryDecisionType.VERIFY_FAILURE);
        assertThat(response.getBody().status()).isEqualTo(RecoveryExecutionStatus.APPLIED);
        assertThat(response.getBody().stateBefore()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(response.getBody().stateAfter()).isEqualTo(TransactionState.VERIFIED_FAILURE);

        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.VERIFIED_FAILURE);
    }

    @Test
    @DisplayName("4. POST /transactions/{id}/recovery/execute with WAIT leaves state unchanged and produces no event")
    void testExecuteRecovery_waitDecision_leavesStateUnchanged() {
        String txId = transactionCoordinator.createTransaction("ORDER-EXEC-03", List.of("PAYMENT"));
        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Started");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Timeout occurred");

        UUID uuid = UUID.fromString(txId);
        // No evidence collected -> decision is WAIT
        int eventCountBefore = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid).size();

        ResponseEntity<TransactionController.RecoveryExecutionResponse> response = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/recovery/execute",
                null,
                TransactionController.RecoveryExecutionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().decision()).isEqualTo(RecoveryDecisionType.WAIT);
        assertThat(response.getBody().status()).isEqualTo(RecoveryExecutionStatus.WAITING);
        assertThat(response.getBody().applied()).isFalse();
        assertThat(response.getBody().stateBefore()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(response.getBody().stateAfter()).isEqualTo(TransactionState.IN_DOUBT);

        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.IN_DOUBT);

        // Verify NO fake event was added
        int eventCountAfter = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid).size();
        assertThat(eventCountAfter).isEqualTo(eventCountBefore);
    }

    @Test
    @DisplayName("5. POST /transactions/{id}/recovery/execute with MANUAL_ESCALATION transitions IN_DOUBT to MANUAL_ESCALATION")
    void testExecuteRecovery_manualEscalation_transitionsToManualEscalation() {
        String txId = transactionCoordinator.createTransaction("ORDER-EXEC-04", List.of("PAYMENT", "ORDER"));
        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Started");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Timeout occurred");

        UUID uuid = UUID.fromString(txId);
        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity("ORDER", 0.90, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.UNKNOWN, 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "ORDER", ReportedState.UNKNOWN, 0.90, Instant.now()));

        ResponseEntity<TransactionController.RecoveryExecutionResponse> response = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/recovery/execute",
                null,
                TransactionController.RecoveryExecutionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().decision()).isEqualTo(RecoveryDecisionType.MANUAL_ESCALATION);
        assertThat(response.getBody().status()).isEqualTo(RecoveryExecutionStatus.APPLIED);
        assertThat(response.getBody().stateBefore()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(response.getBody().stateAfter()).isEqualTo(TransactionState.MANUAL_ESCALATION);

        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.MANUAL_ESCALATION);
    }

    @Test
    @DisplayName("6. Repeated execution of VERIFY_SUCCESS is idempotent and yields ALREADY_APPLIED")
    void testExecuteRecovery_repeatedVerifySuccess_isIdempotent() {
        String txId = transactionCoordinator.createTransaction("ORDER-EXEC-05", List.of("PAYMENT"));
        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Started");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Timeout");

        UUID uuid = UUID.fromString(txId);
        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.SUCCESS, 0.95, Instant.now()));

        // First call: transitions to VERIFIED_SUCCESS
        ResponseEntity<TransactionController.RecoveryExecutionResponse> first = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/recovery/execute",
                null,
                TransactionController.RecoveryExecutionResponse.class
        );
        assertThat(first.getBody().status()).isEqualTo(RecoveryExecutionStatus.APPLIED);
        assertThat(first.getBody().applied()).isTrue();

        int eventCountAfterFirst = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid).size();

        // Second call: ALREADY_APPLIED
        ResponseEntity<TransactionController.RecoveryExecutionResponse> second = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/recovery/execute",
                null,
                TransactionController.RecoveryExecutionResponse.class
        );
        assertThat(second.getBody().status()).isEqualTo(RecoveryExecutionStatus.ALREADY_APPLIED);
        assertThat(second.getBody().applied()).isFalse();
        assertThat(second.getBody().idempotent()).isTrue();
        assertThat(second.getBody().stateBefore()).isEqualTo(TransactionState.VERIFIED_SUCCESS);
        assertThat(second.getBody().stateAfter()).isEqualTo(TransactionState.VERIFIED_SUCCESS);

        // Verify event count did not increase
        int eventCountAfterSecond = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid).size();
        assertThat(eventCountAfterSecond).isEqualTo(eventCountAfterFirst);
    }

    @Test
    @DisplayName("7. Repeated execution of VERIFY_FAILURE is idempotent and yields ALREADY_APPLIED")
    void testExecuteRecovery_repeatedVerifyFailure_isIdempotent() {
        String txId = transactionCoordinator.createTransaction("ORDER-EXEC-06", List.of("PAYMENT"));
        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Started");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Timeout");

        UUID uuid = UUID.fromString(txId);
        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.FAILED, 0.95, Instant.now()));

        // First call
        restTemplate.postForEntity(baseUrl() + "/" + txId + "/recovery/execute", null, TransactionController.RecoveryExecutionResponse.class);

        // Second call
        ResponseEntity<TransactionController.RecoveryExecutionResponse> second = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/recovery/execute",
                null,
                TransactionController.RecoveryExecutionResponse.class
        );
        assertThat(second.getBody().status()).isEqualTo(RecoveryExecutionStatus.ALREADY_APPLIED);
        assertThat(second.getBody().applied()).isFalse();
        assertThat(second.getBody().idempotent()).isTrue();
        assertThat(second.getBody().stateBefore()).isEqualTo(TransactionState.VERIFIED_FAILURE);
        assertThat(second.getBody().stateAfter()).isEqualTo(TransactionState.VERIFIED_FAILURE);
    }

    @Test
    @DisplayName("8. Illegal transition attempt from CREATED state is safely REJECTED")
    void testExecuteRecovery_illegalTransition_returnsRejected() {
        // Transaction left in CREATED state
        String txId = transactionCoordinator.createTransaction("ORDER-EXEC-07", List.of("PAYMENT"));
        UUID uuid = UUID.fromString(txId);

        // Add strong SUCCESS evidence
        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.SUCCESS, 0.95, Instant.now()));

        // Decision will be VERIFY_SUCCESS, but transition CREATED -> VERIFIED_SUCCESS is illegal
        ResponseEntity<TransactionController.RecoveryExecutionResponse> response = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/recovery/execute",
                null,
                TransactionController.RecoveryExecutionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(RecoveryExecutionStatus.REJECTED);
        assertThat(response.getBody().applied()).isFalse();
        assertThat(response.getBody().stateBefore()).isEqualTo(TransactionState.CREATED);
        assertThat(response.getBody().stateAfter()).isEqualTo(TransactionState.CREATED);
        assertThat(response.getBody().reason()).contains("Illegal transition");

        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.CREATED);
    }

    @Test
    @DisplayName("9. Stale decision protection: endpoint calculates decision freshly from current evidence, ignoring any client payload")
    void testExecuteRecovery_staleDecisionProtection() {
        String txId = transactionCoordinator.createTransaction("ORDER-EXEC-08", List.of("PAYMENT"));
        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Started");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Timeout");

        UUID uuid = UUID.fromString(txId);
        // Put FAILED evidence in the DB
        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.FAILED, 0.95, Instant.now()));

        // Even if a malicious client sends a JSON body attempting "decision: VERIFY_SUCCESS"
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<String> roguePayload = new HttpEntity<>("{\"decision\":\"VERIFY_SUCCESS\"}", headers);

        ResponseEntity<TransactionController.RecoveryExecutionResponse> response = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/recovery/execute",
                roguePayload,
                TransactionController.RecoveryExecutionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        // Server derived the decision from real evidence (FAILED), completely ignoring rogue client payload
        assertThat(response.getBody().decision()).isEqualTo(RecoveryDecisionType.VERIFY_FAILURE);
        assertThat(response.getBody().status()).isEqualTo(RecoveryExecutionStatus.APPLIED);
        assertThat(response.getBody().stateAfter()).isEqualTo(TransactionState.VERIFIED_FAILURE);

        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.VERIFIED_FAILURE);
    }
}
