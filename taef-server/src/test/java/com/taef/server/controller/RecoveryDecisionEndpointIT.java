package com.taef.server.controller;

import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.RecoveryDecisionType;
import com.taef.core.model.ReportedState;
import com.taef.core.model.TransactionState;
import com.taef.server.persistence.EvidenceEntity;
import com.taef.server.persistence.EvidenceRepository;
import com.taef.server.persistence.EvidenceSourceEntity;
import com.taef.server.persistence.EvidenceSourceRepository;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class RecoveryDecisionEndpointIT {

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
    @DisplayName("GET /transactions/{id}/recovery/decision for nonexistent transaction returns 404")
    void testGetRecoveryDecisionNonExistentTransaction() {
        String nonExistentId = UUID.randomUUID().toString();

        ResponseEntity<String> response = restTemplate.getForEntity(
                baseUrl() + "/" + nonExistentId + "/recovery/decision",
                String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("GET /transactions/{id}/recovery/decision for transaction with no evidence returns WAIT")
    void testGetRecoveryDecisionNoEvidence() {
        String txId = transactionCoordinator.createTransaction("ORDER-DEC-01", List.of("PAYMENT"));

        ResponseEntity<TransactionController.RecoveryDecisionResponse> response = restTemplate.getForEntity(
                baseUrl() + "/" + txId + "/recovery/decision",
                TransactionController.RecoveryDecisionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().transactionId()).isEqualTo(txId);
        assertThat(response.getBody().decision()).isEqualTo(RecoveryDecisionType.WAIT);
        assertThat(response.getBody().state()).isNull();
        assertThat(response.getBody().confidence()).isEqualTo(0.0);
        assertThat(response.getBody().requiresMoreEvidence()).isTrue();
        assertThat(response.getBody().evidenceCount()).isEqualTo(0);
        assertThat(response.getBody().reason()).contains("No evidence available");
    }

    @Test
    @DisplayName("GET /transactions/{id}/recovery/decision with strong SUCCESS evidence returns VERIFY_SUCCESS")
    void testGetRecoveryDecisionStrongSuccess() {
        String txId = transactionCoordinator.createTransaction("ORDER-DEC-02", List.of("PAYMENT", "ORDER"));
        UUID uuid = UUID.fromString(txId);

        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity("ORDER", 0.90, Instant.now()));

        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.SUCCESS, 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "ORDER", ReportedState.SUCCESS, 0.90, Instant.now()));

        ResponseEntity<TransactionController.RecoveryDecisionResponse> response = restTemplate.getForEntity(
                baseUrl() + "/" + txId + "/recovery/decision",
                TransactionController.RecoveryDecisionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().transactionId()).isEqualTo(txId);
        assertThat(response.getBody().decision()).isEqualTo(RecoveryDecisionType.VERIFY_SUCCESS);
        assertThat(response.getBody().state()).isEqualTo(ReportedState.SUCCESS);
        assertThat(response.getBody().confidence()).isGreaterThanOrEqualTo(0.85).isLessThan(1.0);
        assertThat(response.getBody().threshold()).isEqualTo(0.85);
        assertThat(response.getBody().requiresMoreEvidence()).isFalse();
        assertThat(response.getBody().evidenceCount()).isEqualTo(2);
        assertThat(response.getBody().reason()).contains("SUCCESS");
        assertThat(response.getBody().reason()).contains(">= high threshold 0.85");
    }

    @Test
    @DisplayName("GET /transactions/{id}/recovery/decision with strong FAILED evidence returns VERIFY_FAILURE")
    void testGetRecoveryDecisionStrongFailed() {
        String txId = transactionCoordinator.createTransaction("ORDER-DEC-03", List.of("PAYMENT", "INVENTORY"));
        UUID uuid = UUID.fromString(txId);

        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity("INVENTORY", 0.85, Instant.now()));

        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.FAILED, 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "INVENTORY", ReportedState.FAILED, 0.85, Instant.now()));

        ResponseEntity<TransactionController.RecoveryDecisionResponse> response = restTemplate.getForEntity(
                baseUrl() + "/" + txId + "/recovery/decision",
                TransactionController.RecoveryDecisionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().transactionId()).isEqualTo(txId);
        assertThat(response.getBody().decision()).isEqualTo(RecoveryDecisionType.VERIFY_FAILURE);
        assertThat(response.getBody().state()).isEqualTo(ReportedState.FAILED);
        assertThat(response.getBody().confidence()).isGreaterThanOrEqualTo(0.85).isLessThan(1.0);
        assertThat(response.getBody().threshold()).isEqualTo(0.85);
        assertThat(response.getBody().requiresMoreEvidence()).isFalse();
        assertThat(response.getBody().reason()).contains("FAILED");
        assertThat(response.getBody().reason()).contains(">= high threshold 0.85");
    }

    @Test
    @DisplayName("GET /transactions/{id}/recovery/decision with conflicting mid-confidence evidence returns WAIT")
    void testGetRecoveryDecisionConflictingMidConfidence() {
        String txId = transactionCoordinator.createTransaction("ORDER-DEC-04", List.of("PAYMENT", "ORDER", "INVENTORY"));
        UUID uuid = UUID.fromString(txId);

        // Required math benchmark scenario:
        // PAYMENT: 0.95 SUCCESS
        // ORDER: 0.90 SUCCESS
        // INVENTORY: 0.85 FAILED
        // Fused confidence: SUCCESS = ~0.7146, which is between low (0.50) and high (0.85) -> WAIT
        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity("ORDER", 0.90, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity("INVENTORY", 0.85, Instant.now()));

        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.SUCCESS, 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "ORDER", ReportedState.SUCCESS, 0.90, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "INVENTORY", ReportedState.FAILED, 0.85, Instant.now()));

        ResponseEntity<TransactionController.RecoveryDecisionResponse> response = restTemplate.getForEntity(
                baseUrl() + "/" + txId + "/recovery/decision",
                TransactionController.RecoveryDecisionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().decision()).isEqualTo(RecoveryDecisionType.WAIT);
        assertThat(response.getBody().state()).isEqualTo(ReportedState.SUCCESS);
        assertThat(response.getBody().confidence()).isBetween(0.50, 0.85);
        assertThat(response.getBody().requiresMoreEvidence()).isTrue();
        assertThat(response.getBody().reason()).contains("between low threshold 0.50 and high threshold 0.85");
    }

    @Test
    @DisplayName("GET /transactions/{id}/recovery/decision with UNKNOWN dominant evidence returns MANUAL_ESCALATION")
    void testGetRecoveryDecisionUnknownDominant() {
        String txId = transactionCoordinator.createTransaction("ORDER-DEC-05", List.of("PAYMENT", "ORDER"));
        UUID uuid = UUID.fromString(txId);

        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity("ORDER", 0.90, Instant.now()));

        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.UNKNOWN, 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "ORDER", ReportedState.UNKNOWN, 0.90, Instant.now()));

        ResponseEntity<TransactionController.RecoveryDecisionResponse> response = restTemplate.getForEntity(
                baseUrl() + "/" + txId + "/recovery/decision",
                TransactionController.RecoveryDecisionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().decision()).isEqualTo(RecoveryDecisionType.MANUAL_ESCALATION);
        assertThat(response.getBody().state()).isEqualTo(ReportedState.UNKNOWN);
        assertThat(response.getBody().confidence()).isGreaterThanOrEqualTo(0.85).isLessThan(1.0);
        assertThat(response.getBody().requiresMoreEvidence()).isFalse();
        assertThat(response.getBody().reason()).contains("UNKNOWN");
        assertThat(response.getBody().reason()).contains("outcome indeterminate");
    }

    @Test
    @DisplayName("GET /transactions/{id}/recovery/decision does NOT modify transaction state")
    void testGetRecoveryDecisionDoesNotModifyTransactionState() {
        String txId = transactionCoordinator.createTransaction("ORDER-DEC-06", List.of("PAYMENT"));
        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Started");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Simulated network timeout");

        UUID uuid = UUID.fromString(txId);

        // Add strong SUCCESS evidence
        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.SUCCESS, 0.95, Instant.now()));

        // Call the recovery decision endpoint
        ResponseEntity<TransactionController.RecoveryDecisionResponse> response = restTemplate.getForEntity(
                baseUrl() + "/" + txId + "/recovery/decision",
                TransactionController.RecoveryDecisionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().decision()).isEqualTo(RecoveryDecisionType.VERIFY_SUCCESS);

        // Verify transaction state in DB remains IN_DOUBT (NOT automatically changed to VERIFIED_SUCCESS)
        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.IN_DOUBT);
    }
}
