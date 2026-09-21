package com.taef.server.controller;

import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.ReportedState;
import com.taef.core.model.TransactionState;
import com.taef.server.evidence.EvidenceCollectorImpl;
import com.taef.server.persistence.EvidenceEntity;
import com.taef.server.persistence.EvidenceRepository;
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

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class EvidenceCollectionEndpointIT {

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

    private String baseUrl() {
        return "http://localhost:" + port + "/transactions";
    }

    @Test
    @DisplayName("8. REST collection endpoint triggers collection and returns 200 OK with DTO")
    void testCollectEvidenceEndpointSuccess() {
        String txId = transactionCoordinator.createTransaction("ORDER-REST-01", List.of("PAYMENT-1"));

        ResponseEntity<TransactionController.EvidenceCollectionResponse> response = restTemplate.postForEntity(
                baseUrl() + "/" + txId + "/evidence/collect",
                null,
                TransactionController.EvidenceCollectionResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().transactionId()).isEqualTo(txId);
        // Returns DTO collection (either from registered sources or empty if external simulators are offline)
        assertThat(response.getBody().evidence()).isNotNull();
    }

    @Test
    @DisplayName("9. REST collection endpoint returns 404 for nonexistent transaction")
    void testCollectEvidenceEndpointNotFound() {
        String randomId = UUID.randomUUID().toString();

        ResponseEntity<Map> response = restTemplate.postForEntity(
                baseUrl() + "/" + randomId + "/evidence/collect",
                null,
                Map.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("error")).isEqualTo("transaction not found");
    }
}
