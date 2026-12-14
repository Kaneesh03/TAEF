package com.taef.server.controller;

import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.ReportedState;
import com.taef.server.persistence.EvidenceEntity;
import com.taef.server.persistence.EvidenceRepository;
import com.taef.server.persistence.EvidenceSourceEntity;
import com.taef.server.persistence.EvidenceSourceRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class EvidenceFusionEndpointIT {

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
    @DisplayName("GET /transactions/{id}/evidence/fusion returns fused result for collected evidence")
    void testGetFusionResultWithEvidence() {
        String txId = transactionCoordinator.createTransaction("ORDER-FUSION-01", List.of("PAYMENT", "INVENTORY"));
        UUID uuid = UUID.fromString(txId);

        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity("INVENTORY", 0.85, Instant.now()));

        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.SUCCESS, 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "INVENTORY", ReportedState.SUCCESS, 0.85, Instant.now()));

        ResponseEntity<TransactionController.FusionResponse> response = restTemplate.getForEntity(
                baseUrl() + "/" + txId + "/evidence/fusion",
                TransactionController.FusionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().transactionId()).isEqualTo(txId);
        assertThat(response.getBody().decidedState()).isEqualTo(ReportedState.SUCCESS);
        assertThat(response.getBody().confidence()).isGreaterThanOrEqualTo(0.85).isLessThan(1.0);
        assertThat(response.getBody().evidenceCount()).isEqualTo(2);
        assertThat(response.getBody().scoresByState()).containsEntry(ReportedState.SUCCESS, 1.0);
        assertThat(response.getBody().scoresByState()).containsEntry(ReportedState.FAILED, 0.0);
    }

    @Test
    @DisplayName("GET /transactions/{id}/evidence/fusion for existing transaction with no evidence returns empty/zero result")
    void testGetFusionResultWithNoEvidence() {
        String txId = transactionCoordinator.createTransaction("ORDER-FUSION-02", List.of());

        ResponseEntity<TransactionController.FusionResponse> response = restTemplate.getForEntity(
                baseUrl() + "/" + txId + "/evidence/fusion",
                TransactionController.FusionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().transactionId()).isEqualTo(txId);
        assertThat(response.getBody().decidedState()).isEqualTo(ReportedState.UNKNOWN);
        assertThat(response.getBody().confidence()).isEqualTo(0.0);
        assertThat(response.getBody().evidenceCount()).isEqualTo(0);
        assertThat(response.getBody().scoresByState()).containsEntry(ReportedState.SUCCESS, 0.0);
    }

    @Test
    @DisplayName("GET /transactions/{id}/evidence/fusion for nonexistent transaction returns 404")
    void testGetFusionResultNotFound() {
        String randomId = UUID.randomUUID().toString();

        ResponseEntity<Map> response = restTemplate.getForEntity(
                baseUrl() + "/" + randomId + "/evidence/fusion",
                Map.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("error")).isEqualTo("transaction not found");
    }

    @Test
    @DisplayName("GET /transactions/{id}/evidence/fusion reflects conflicting evidence proportionally")
    void testGetFusionResultConflictingEvidence() {
        String txId = transactionCoordinator.createTransaction("ORDER-FUSION-03", List.of("PAYMENT", "ORDER"));
        UUID uuid = UUID.fromString(txId);

        evidenceSourceRepository.save(new EvidenceSourceEntity("PAYMENT", 0.95, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity("ORDER", 0.50, Instant.now()));

        evidenceRepository.save(new EvidenceEntity(uuid, "PAYMENT", ReportedState.SUCCESS, 0.95, Instant.now()));
        evidenceRepository.save(new EvidenceEntity(uuid, "ORDER", ReportedState.FAILED, 0.50, Instant.now()));

        ResponseEntity<TransactionController.FusionResponse> response = restTemplate.getForEntity(
                baseUrl() + "/" + txId + "/evidence/fusion",
                TransactionController.FusionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().decidedState()).isEqualTo(ReportedState.SUCCESS);
        assertThat(response.getBody().confidence()).isGreaterThan(0.60);
        assertThat(response.getBody().evidenceCount()).isEqualTo(2);
        assertThat(response.getBody().scoresByState().get(ReportedState.SUCCESS))
                .isGreaterThan(response.getBody().scoresByState().get(ReportedState.FAILED));
    }
}
