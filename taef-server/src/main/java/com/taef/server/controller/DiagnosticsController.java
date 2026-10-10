package com.taef.server.controller;

import com.taef.server.engine.RecoveryWorker;
import com.taef.server.observability.RecoveryMetricsRegistry;
import com.taef.server.persistence.ResourceReservationRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * Read-only diagnostics controller exposing operational status,
 * in-memory recovery metrics, and resource reservation lease health.
 */
@RestController
@RequestMapping("/diagnostics")
public class DiagnosticsController {

    private final RecoveryMetricsRegistry metricsRegistry;
    private final RecoveryWorker recoveryWorker;
    private final ResourceReservationRepository reservationRepository;
    private final boolean workerEnabled;
    private final long workerIntervalMs;
    private final int workerBatchSize;

    public DiagnosticsController(
            RecoveryMetricsRegistry metricsRegistry,
            RecoveryWorker recoveryWorker,
            ResourceReservationRepository reservationRepository,
            @Value("${taef.recovery.worker.enabled:false}") boolean workerEnabled,
            @Value("${taef.recovery.worker.interval:5000}") long workerIntervalMs,
            @Value("${taef.recovery.worker.batch-size:10}") int workerBatchSize) {
        this.metricsRegistry = metricsRegistry;
        this.recoveryWorker = recoveryWorker;
        this.reservationRepository = reservationRepository;
        this.workerEnabled = workerEnabled;
        this.workerIntervalMs = workerIntervalMs;
        this.workerBatchSize = workerBatchSize;
    }

    @GetMapping("/worker")
    public ResponseEntity<WorkerStatusResponse> getWorkerStatus() {
        RecoveryMetricsRegistry.RecoveryMetricsSnapshot snapshot = metricsRegistry.getSnapshot();
        return ResponseEntity.ok(new WorkerStatusResponse(
                workerEnabled,
                workerIntervalMs,
                workerBatchSize,
                snapshot.lastCycleTimestamp(),
                snapshot.lastSuccessfulCycleTimestamp(),
                snapshot.lastCycleDurationMs(),
                snapshot.lastCycleStatus() != null ? snapshot.lastCycleStatus().name() : null,
                snapshot.lastCycleCandidatesCount(),
                snapshot.lastCycleSuccessCount(),
                snapshot.lastCycleFailureCount()
        ));
    }

    @GetMapping("/metrics")
    public ResponseEntity<MetricsResponse> getMetrics() {
        RecoveryMetricsRegistry.RecoveryMetricsSnapshot snapshot = metricsRegistry.getSnapshot();
        return ResponseEntity.ok(new MetricsResponse(
                snapshot.recoveriesAttempted(),
                snapshot.recoveriesCompleted(),
                snapshot.recoveriesCompensated(),
                snapshot.recoveriesEscalated(),
                snapshot.retriesScheduled(),
                snapshot.expiredLeasesReclaimed(),
                snapshot.exhaustedTransactionsEscalated(),
                snapshot.snapshotTimestamp()
        ));
    }

    @GetMapping("/leases")
    public ResponseEntity<LeasesDiagnosticsResponse> getLeasesDiagnostics() {
        Instant now = Instant.now();
        long totalReservations = reservationRepository.count();
        long activeReserved = reservationRepository.countActiveReserved(now);
        long expiredReserved = reservationRepository.countExpiredReserved(now);
        long committed = reservationRepository.countByStatus("COMMITTED");
        long released = reservationRepository.countByStatus("RELEASED");
        long cancelled = reservationRepository.countByStatus("CANCELLED");
        long expired = reservationRepository.countByStatus("EXPIRED");

        return ResponseEntity.ok(new LeasesDiagnosticsResponse(
                totalReservations,
                activeReserved,
                expiredReserved,
                committed,
                released,
                cancelled,
                expired,
                now
        ));
    }

    public record WorkerStatusResponse(
            boolean enabled,
            long intervalMs,
            int batchSize,
            Instant lastCycleTimestamp,
            Instant lastSuccessfulCycleTimestamp,
            Long lastCycleDurationMs,
            String lastCycleStatus,
            int lastCycleCandidatesCount,
            int lastCycleSuccessCount,
            int lastCycleFailureCount
    ) {}

    public record MetricsResponse(
            long recoveriesAttempted,
            long recoveriesCompleted,
            long recoveriesCompensated,
            long recoveriesEscalated,
            long retriesScheduled,
            long expiredLeasesReclaimed,
            long exhaustedTransactionsEscalated,
            Instant snapshotTimestamp
    ) {}

    public record LeasesDiagnosticsResponse(
            long totalReservations,
            long activeReserved,
            long expiredReserved,
            long committed,
            long released,
            long cancelled,
            long expired,
            Instant snapshotTimestamp
    ) {}
}
