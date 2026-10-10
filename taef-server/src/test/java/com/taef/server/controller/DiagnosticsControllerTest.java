package com.taef.server.controller;

import com.taef.server.engine.RecoveryWorker;
import com.taef.server.observability.RecoveryMetricsRegistry;
import com.taef.server.persistence.ResourceReservationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.lang.reflect.Proxy;

import static org.assertj.core.api.Assertions.assertThat;

class DiagnosticsControllerTest {

    private RecoveryMetricsRegistry metricsRegistry;
    private ResourceReservationRepository reservationRepository;
    private DiagnosticsController controller;

    @BeforeEach
    void setUp() {
        metricsRegistry = new RecoveryMetricsRegistry();

        // Use JDK dynamic proxy to avoid ByteBuddy reflection issues on Java 21
        reservationRepository = (ResourceReservationRepository) Proxy.newProxyInstance(
                ResourceReservationRepository.class.getClassLoader(),
                new Class<?>[]{ResourceReservationRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "count" -> 10L;
                    case "countActiveReserved" -> 4L;
                    case "countExpiredReserved" -> 2L;
                    case "countByStatus" -> {
                        String status = (String) args[0];
                        yield switch (status) {
                            case "COMMITTED" -> 2L;
                            case "RELEASED" -> 1L;
                            case "CANCELLED" -> 1L;
                            case "EXPIRED" -> 0L;
                            default -> 0L;
                        };
                    }
                    default -> null;
                }
        );

        controller = new DiagnosticsController(
                metricsRegistry,
                null,
                reservationRepository,
                true,
                5000L,
                15
        );
    }

    @Test
    @DisplayName("GET /diagnostics/worker returns configured worker properties and last cycle metadata")
    void getWorkerStatus_returnsConfigAndCycleStats() {
        metricsRegistry.recordCycleExecution(10, 8, 2, 450);

        ResponseEntity<DiagnosticsController.WorkerStatusResponse> response = controller.getWorkerStatus();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        DiagnosticsController.WorkerStatusResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.enabled()).isTrue();
        assertThat(body.intervalMs()).isEqualTo(5000L);
        assertThat(body.batchSize()).isEqualTo(15);
        assertThat(body.lastCycleStatus()).isEqualTo("PARTIAL_FAILURE");
        assertThat(body.lastCycleCandidatesCount()).isEqualTo(10);
        assertThat(body.lastCycleSuccessCount()).isEqualTo(8);
        assertThat(body.lastCycleFailureCount()).isEqualTo(2);
        assertThat(body.lastCycleDurationMs()).isEqualTo(450L);
        assertThat(body.lastCycleTimestamp()).isNotNull();
    }

    @Test
    @DisplayName("GET /diagnostics/metrics returns cumulative counters snapshot")
    void getMetrics_returnsCumulativeCounters() {
        metricsRegistry.incrementRecoveriesAttempted();
        metricsRegistry.incrementRecoveriesAttempted();
        metricsRegistry.incrementRecoveriesCompleted();
        metricsRegistry.incrementRecoveriesCompensated();
        metricsRegistry.incrementRecoveriesEscalated();
        metricsRegistry.incrementRetriesScheduled();
        registryRecordHousekeeping();

        ResponseEntity<DiagnosticsController.MetricsResponse> response = controller.getMetrics();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        DiagnosticsController.MetricsResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.recoveriesAttempted()).isEqualTo(2);
        assertThat(body.recoveriesCompleted()).isEqualTo(1);
        assertThat(body.recoveriesCompensated()).isEqualTo(1);
        assertThat(body.recoveriesEscalated()).isEqualTo(1);
        assertThat(body.retriesScheduled()).isEqualTo(1);
        assertThat(body.expiredLeasesReclaimed()).isEqualTo(4);
        assertThat(body.exhaustedTransactionsEscalated()).isEqualTo(2);
        assertThat(body.snapshotTimestamp()).isNotNull();
    }

    private void registryRecordHousekeeping() {
        metricsRegistry.recordExpiredLeasesReclaimed(4);
        metricsRegistry.recordExhaustedTransactionsEscalated(2);
    }

    @Test
    @DisplayName("GET /diagnostics/leases returns grouped reservation statistics")
    void getLeasesDiagnostics_returnsGroupedStats() {
        ResponseEntity<DiagnosticsController.LeasesDiagnosticsResponse> response = controller.getLeasesDiagnostics();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        DiagnosticsController.LeasesDiagnosticsResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.totalReservations()).isEqualTo(10L);
        assertThat(body.activeReserved()).isEqualTo(4L);
        assertThat(body.expiredReserved()).isEqualTo(2L);
        assertThat(body.committed()).isEqualTo(2L);
        assertThat(body.released()).isEqualTo(1L);
        assertThat(body.cancelled()).isEqualTo(1L);
        assertThat(body.expired()).isEqualTo(0L);
        assertThat(body.snapshotTimestamp()).isNotNull();
    }
}
