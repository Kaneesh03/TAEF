package com.taef.server.demo;

import com.taef.core.model.TransactionState;
import com.taef.server.controller.DiagnosticsController;
import com.taef.server.observability.RecoveryMetricsRegistry;
import com.taef.server.observability.TransactionAuditService;
import com.taef.server.persistence.EvidenceRepository;
import com.taef.server.persistence.EvidenceSourceRepository;
import com.taef.server.persistence.ResourceRepository;
import com.taef.server.persistence.ResourceReservationRepository;
import com.taef.server.persistence.TransactionEventRepository;
import com.taef.server.persistence.TransactionRepository;
import com.taef.server.evidence.EvidenceSourceRegistry;
import org.junit.jupiter.api.BeforeEach;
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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class DemonstrationScenarioIT {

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
        registry.add("taef.recovery.stuck-threshold", () -> "30s");
        registry.add("taef.recovery.worker.enabled", () -> "false");
        registry.add("taef.recovery.worker.batch-size", () -> "10");
        registry.add("taef.demo.enabled", () -> "true");
    }

    @LocalServerPort
    private int port;

    @Autowired
    private DemonstrationService demonstrationService;

    @Autowired
    private RecoveryMetricsRegistry metricsRegistry;

    @Autowired
    private TransactionAuditService auditService;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEventRepository transactionEventRepository;

    @Autowired
    private EvidenceRepository evidenceRepository;

    @Autowired
    private EvidenceSourceRepository evidenceSourceRepository;

    @Autowired
    private ResourceReservationRepository resourceReservationRepository;

    @Autowired
    private ResourceRepository resourceRepository;

    @Autowired
    private EvidenceSourceRegistry evidenceSourceRegistry;

    @BeforeEach
    void cleanUp() {
        evidenceSourceRegistry.clear();
        resourceReservationRepository.deleteAll();
        resourceRepository.deleteAll();
        evidenceRepository.deleteAll();
        evidenceSourceRepository.deleteAll();
        transactionEventRepository.deleteAll();
        transactionRepository.deleteAll();
        metricsRegistry.reset();
    }

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    @Test
    @DisplayName("Scenario 1: Transient success recovers in-doubt transaction to COMPLETED with committed reservation")
    void testScenario_TransientSuccess() {
        DemonstrationService.ScenarioExecutionResult result =
                demonstrationService.runScenario("transient-success");

        assertThat(result.success()).isTrue();
        assertThat(result.finalStatus()).isEqualTo(TransactionState.COMPLETED.name());

        RecoveryMetricsRegistry.RecoveryMetricsSnapshot metrics = metricsRegistry.getSnapshot();
        assertThat(metrics.recoveriesCompleted()).isGreaterThanOrEqualTo(1);

        TransactionAuditService.TransactionAuditResponse audit =
                auditService.buildAuditTimeline(result.transactionId());

        assertThat(audit.transaction().status()).isEqualTo(TransactionState.COMPLETED.name());
        assertThat(audit.timeline()).isNotEmpty();
        assertThat(audit.latestFusion().available()).isTrue();
        assertThat(audit.latestFusion().decidedState()).isEqualTo("SUCCESS");
        assertThat(audit.latestDecision().available()).isTrue();
        assertThat(audit.latestDecision().decision()).isEqualTo("VERIFY_SUCCESS");
        assertThat(audit.reservations()).isNotEmpty();
        assertThat(audit.reservations().get(0).status()).isEqualTo("COMMITTED");
    }

    @Test
    @DisplayName("Scenario 2: Permanent failure compensates in-doubt transaction to COMPENSATED with released reservation")
    void testScenario_PermanentFailure() {
        DemonstrationService.ScenarioExecutionResult result =
                demonstrationService.runScenario("permanent-failure");

        assertThat(result.success()).isTrue();
        assertThat(result.finalStatus()).isEqualTo(TransactionState.COMPENSATED.name());

        RecoveryMetricsRegistry.RecoveryMetricsSnapshot metrics = metricsRegistry.getSnapshot();
        assertThat(metrics.recoveriesCompensated()).isGreaterThanOrEqualTo(1);

        TransactionAuditService.TransactionAuditResponse audit =
                auditService.buildAuditTimeline(result.transactionId());

        assertThat(audit.transaction().status()).isEqualTo(TransactionState.COMPENSATED.name());
        assertThat(audit.latestFusion().available()).isTrue();
        assertThat(audit.latestFusion().decidedState()).isEqualTo("FAILED");
        assertThat(audit.latestDecision().available()).isTrue();
        assertThat(audit.latestDecision().decision()).isEqualTo("VERIFY_FAILURE");
        assertThat(audit.reservations()).isNotEmpty();
        assertThat(audit.reservations().get(0).status()).isEqualTo("RELEASED");
    }

    @Test
    @DisplayName("Scenario 3: Conflicting evidence leads to retry exhaustion and transitions to MANUAL_ESCALATION")
    void testScenario_ConflictingEscalation() {
        DemonstrationService.ScenarioExecutionResult result =
                demonstrationService.runScenario("conflicting-escalation");

        assertThat(result.success()).isTrue();
        assertThat(result.finalStatus()).isEqualTo(TransactionState.MANUAL_ESCALATION.name());

        RecoveryMetricsRegistry.RecoveryMetricsSnapshot metrics = metricsRegistry.getSnapshot();
        assertThat(metrics.exhaustedTransactionsEscalated()).isGreaterThanOrEqualTo(1);

        TransactionAuditService.TransactionAuditResponse audit =
                auditService.buildAuditTimeline(result.transactionId());

        assertThat(audit.transaction().status()).isEqualTo(TransactionState.MANUAL_ESCALATION.name());
        assertThat(audit.timeline()).anyMatch(e ->
                e.eventType().equals("STATE_TRANSITION") &&
                        e.description().contains("MANUAL_ESCALATION"));
    }

    @Test
    @DisplayName("Demo API: POST /demo/scenarios/{name} successfully triggers scenario via REST when enabled")
    void testDemoController_HttpEndpoint() {
        ResponseEntity<DemonstrationService.ScenarioExecutionResult> response =
                restTemplate.postForEntity(
                        baseUrl() + "/demo/scenarios/transient-success",
                        null,
                        DemonstrationService.ScenarioExecutionResult.class
                );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        DemonstrationService.ScenarioExecutionResult body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.success()).isTrue();
        assertThat(body.scenarioName()).isEqualTo("transient-success");
        assertThat(body.finalStatus()).isEqualTo(TransactionState.COMPLETED.name());
    }

    @Test
    @DisplayName("Diagnostics API: Validates live responses for /diagnostics/worker, /metrics, and /leases")
    void testDiagnosticsEndpoints_IntegrationSnapshot() {
        demonstrationService.runScenario("transient-success");

        // 1. Worker diagnostics
        ResponseEntity<DiagnosticsController.WorkerStatusResponse> workerResp =
                restTemplate.getForEntity(baseUrl() + "/diagnostics/worker", DiagnosticsController.WorkerStatusResponse.class);
        assertThat(workerResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(workerResp.getBody()).isNotNull();
        assertThat(workerResp.getBody().enabled()).isFalse();

        // 2. Metrics diagnostics
        ResponseEntity<DiagnosticsController.MetricsResponse> metricsResp =
                restTemplate.getForEntity(baseUrl() + "/diagnostics/metrics", DiagnosticsController.MetricsResponse.class);
        assertThat(metricsResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(metricsResp.getBody()).isNotNull();
        assertThat(metricsResp.getBody().recoveriesCompleted()).isGreaterThanOrEqualTo(1);

        // 3. Leases diagnostics
        ResponseEntity<DiagnosticsController.LeasesDiagnosticsResponse> leasesResp =
                restTemplate.getForEntity(baseUrl() + "/diagnostics/leases", DiagnosticsController.LeasesDiagnosticsResponse.class);
        assertThat(leasesResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(leasesResp.getBody()).isNotNull();
        assertThat(leasesResp.getBody().totalReservations()).isGreaterThanOrEqualTo(1);
        assertThat(leasesResp.getBody().committed()).isGreaterThanOrEqualTo(1);

        // 4. Audit endpoint via REST
        String txId = workerResp.getBody() != null ?
                transactionRepository.findAll().get(0).getTransactionId().toString() :
                UUID.randomUUID().toString();
        ResponseEntity<TransactionAuditService.TransactionAuditResponse> auditResp =
                restTemplate.getForEntity(baseUrl() + "/transactions/" + txId + "/audit",
                        TransactionAuditService.TransactionAuditResponse.class);
        assertThat(auditResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(auditResp.getBody()).isNotNull();
        assertThat(auditResp.getBody().transaction().transactionId()).isEqualTo(txId);
    }

    @Test
    @DisplayName("Scenario 4: Trust learning scenario executes 3 rounds with decaying flaky source and reinforcing honest sources")
    void testTrustLearningScenario_endToEnd() {
        ResponseEntity<DemonstrationService.ScenarioExecutionResult> response =
                restTemplate.postForEntity(baseUrl() + "/demo/scenarios/trust-learning", null, DemonstrationService.ScenarioExecutionResult.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        DemonstrationService.ScenarioExecutionResult body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.success()).isTrue();
        assertThat(body.scenarioName()).isEqualTo("trust-learning");
        assertThat(body.finalStatus()).isEqualTo(TransactionState.COMPENSATED.name());
        assertThat(body.rounds()).hasSize(3);

        DemonstrationService.TrustLearningRoundResult r1 = body.rounds().get(0);
        DemonstrationService.TrustLearningRoundResult r2 = body.rounds().get(1);
        DemonstrationService.TrustLearningRoundResult r3 = body.rounds().get(2);

        assertThat(r1.reliabilityA()).isCloseTo(0.72, org.assertj.core.api.Assertions.within(1e-4));
        assertThat(r2.reliabilityA()).isCloseTo(0.648, org.assertj.core.api.Assertions.within(1e-4));
        assertThat(r3.reliabilityA()).isCloseTo(0.5832, org.assertj.core.api.Assertions.within(1e-4));

        assertThat(r1.reliabilityH1()).isCloseTo(0.955, org.assertj.core.api.Assertions.within(1e-4));
        assertThat(r2.reliabilityH1()).isCloseTo(0.9595, org.assertj.core.api.Assertions.within(1e-4));
        assertThat(r3.reliabilityH1()).isCloseTo(0.96355, org.assertj.core.api.Assertions.within(1e-4));

        assertThat(r1.fusedConfidence()).isGreaterThanOrEqualTo(0.85);
    }
}
