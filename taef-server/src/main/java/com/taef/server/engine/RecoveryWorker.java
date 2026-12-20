package com.taef.server.engine;

import com.taef.core.engine.ResourceManager;
import com.taef.core.model.TransactionState;
import com.taef.server.observability.RecoveryMetricsRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Scheduled background worker that periodically discovers stuck in-doubt transactions,
 * atomically claims eligible candidates with exponential backoff scheduling, and drives
 * end-to-end recovery through {@link AutonomousRecoveryPipeline}.
 *
 * <p>Also executes dual housekeeping on every cycle:
 * <ul>
 *   <li>Reclaims expired resource reservations via {@link ResourceManager#reclaimExpired()}</li>
 *   <li>Escalates retry-exhausted transactions via {@link StuckTransactionDetector#escalateExhaustedTransactions()}</li>
 * </ul>
 */
@Component
public class RecoveryWorker {

    private static final Logger log = LoggerFactory.getLogger(RecoveryWorker.class);

    private final StuckTransactionDetector stuckTransactionDetector;
    private final AutonomousRecoveryPipeline autonomousRecoveryPipeline;
    private final ResourceManager resourceManager;
    private final RecoveryMetricsRegistry metricsRegistry;
    private final boolean enabled;
    private final int batchSize;

    public RecoveryWorker(
            StuckTransactionDetector stuckTransactionDetector,
            AutonomousRecoveryPipeline autonomousRecoveryPipeline,
            ResourceManager resourceManager,
            @Value("${taef.recovery.worker.enabled:false}") boolean enabled,
            @Value("${taef.recovery.worker.batch-size:10}") int batchSize) {
        this(stuckTransactionDetector, autonomousRecoveryPipeline, resourceManager, new RecoveryMetricsRegistry(), enabled, batchSize);
    }

    @Autowired
    public RecoveryWorker(
            StuckTransactionDetector stuckTransactionDetector,
            AutonomousRecoveryPipeline autonomousRecoveryPipeline,
            ResourceManager resourceManager,
            RecoveryMetricsRegistry metricsRegistry,
            @Value("${taef.recovery.worker.enabled:false}") boolean enabled,
            @Value("${taef.recovery.worker.batch-size:10}") int batchSize) {
        this.stuckTransactionDetector = Objects.requireNonNull(stuckTransactionDetector, "stuckTransactionDetector must not be null");
        this.autonomousRecoveryPipeline = Objects.requireNonNull(autonomousRecoveryPipeline, "autonomousRecoveryPipeline must not be null");
        this.resourceManager = Objects.requireNonNull(resourceManager, "resourceManager must not be null");
        this.metricsRegistry = metricsRegistry != null ? metricsRegistry : new RecoveryMetricsRegistry();
        this.enabled = enabled;
        this.batchSize = batchSize > 0 ? batchSize : 10;
    }

    @Value("${taef.recovery.ready-file:}")
    private String readyFile = "";

    @Scheduled(fixedDelayString = "${taef.recovery.worker.interval:5000}")
    public void scheduledSweep() {
        // Avoid spending retries while the persistent storefront is still starting.
        if (!readyFile.isBlank() && !java.nio.file.Files.isRegularFile(java.nio.file.Path.of(readyFile))) return;
        if (!enabled) {
            log.trace("Recovery worker scheduled sweep skipped: worker is disabled");
            return;
        }
        runRecoveryCycle();
    }

    /**
     * Executes a single synchronous recovery cycle including dual housekeeping
     * and candidate processing bounded by {@code batchSize}.
     *
     * @return summary of work executed during this cycle
     */
    public RecoveryCycleResult runRecoveryCycle() {
        long startTime = System.currentTimeMillis();
        log.info("Starting recovery worker cycle (batchSize={})", batchSize);
        autonomousRecoveryPipeline.resumeDueDeliveries(batchSize);

        // Step 1: Housekeeping — Reclaim expired leases
        int reclaimedLeases = 0;
        try {
            reclaimedLeases = resourceManager.reclaimExpired();
            if (reclaimedLeases > 0) {
                log.info("Housekeeping: Reclaimed {} expired resource lease(s)", reclaimedLeases);
            }
            metricsRegistry.recordExpiredLeasesReclaimed(reclaimedLeases);
        } catch (Exception e) {
            log.error("Housekeeping: Failed to reclaim expired resource leases: {}", e.getMessage(), e);
        }

        // Step 2: Housekeeping — Escalate retry-exhausted transactions
        int escalatedTransactions = 0;
        try {
            escalatedTransactions = stuckTransactionDetector.escalateExhaustedTransactions();
            if (escalatedTransactions > 0) {
                log.info("Housekeeping: Escalated {} exhausted transaction(s) to MANUAL_ESCALATION", escalatedTransactions);
            }
            metricsRegistry.recordExhaustedTransactionsEscalated(escalatedTransactions);
        } catch (Exception e) {
            log.error("Housekeeping: Failed to escalate exhausted transactions: {}", e.getMessage(), e);
        }

        // Step 3: Candidate Discovery
        List<UUID> stuckIds;
        try {
            stuckIds = stuckTransactionDetector.detectStuckTransactions();
        } catch (Exception e) {
            log.error("Failed to query stuck transactions: {}", e.getMessage(), e);
            long durationMs = System.currentTimeMillis() - startTime;
            metricsRegistry.recordCycleExecution(0, 0, 1, durationMs);
            return new RecoveryCycleResult(0, 0, 0, reclaimedLeases, escalatedTransactions);
        }

        int candidatesDetected = stuckIds.size();
        List<UUID> batch = stuckIds.stream().limit(batchSize).toList();

        int candidatesClaimed = 0;
        int candidatesProcessed = 0;
        int candidatesFailed = 0;

        // Step 4: Atomic Claiming & Pipeline Invocation with per-candidate exception isolation
        for (UUID txId : batch) {
            try {
                boolean claimed = stuckTransactionDetector.claimAndScheduleRetry(txId);
                if (!claimed) {
                    log.debug("Candidate {} could not be claimed (lost race or state changed); skipping", txId);
                    continue;
                }

                candidatesClaimed++;
                metricsRegistry.incrementRetriesScheduled();
                metricsRegistry.incrementRecoveriesAttempted();
                log.info("Claimed candidate {} for recovery; starting pipeline execution", txId);

                AutonomousRecoveryPipeline.RecoveryPipelineResult result =
                        autonomousRecoveryPipeline.processTransaction(txId.toString());

                if (result.stateAfter() == TransactionState.IN_DOUBT
                        && stuckTransactionDetector.escalateIfExhausted(txId)) {
                    escalatedTransactions++;
                    metricsRegistry.recordExhaustedTransactionsEscalated(1);
                    metricsRegistry.incrementRecoveriesEscalated();
                    candidatesProcessed++;
                    continue;
                }
                if (result.success()) {
                    candidatesProcessed++;
                    if (result.stateAfter() == TransactionState.COMPLETED) {
                        metricsRegistry.incrementRecoveriesCompleted();
                    } else if (result.stateAfter() == TransactionState.COMPENSATED) {
                        metricsRegistry.incrementRecoveriesCompensated();
                    }
                } else {
                    candidatesFailed++;
                    if (result.stateAfter() == TransactionState.MANUAL_ESCALATION) {
                        metricsRegistry.incrementRecoveriesEscalated();
                    }
                }

                log.info("Pipeline completed for transaction {}: success={}, outcomeState={}, status={}",
                        txId, result.success(), result.stateAfter(), result.executionStatus());

            } catch (Exception e) {
                candidatesFailed++;
                // Per-transaction error isolation: one candidate failure never aborts other candidates in batch
                log.error("Unhandled error processing recovery candidate {}: {}", txId, e.getMessage(), e);
            }
        }

        long durationMs = System.currentTimeMillis() - startTime;
        metricsRegistry.recordCycleExecution(candidatesClaimed, candidatesProcessed, candidatesFailed, durationMs);

        log.info("Completed recovery worker cycle: detected={}, claimed={}, processed={}, failed={}, durationMs={}, reclaimedLeases={}, escalated={}",
                candidatesDetected, candidatesClaimed, candidatesProcessed, candidatesFailed, durationMs, reclaimedLeases, escalatedTransactions);

        return new RecoveryCycleResult(
                candidatesDetected,
                candidatesClaimed,
                candidatesProcessed,
                reclaimedLeases,
                escalatedTransactions
        );
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public RecoveryMetricsRegistry getMetricsRegistry() {
        return metricsRegistry;
    }

    public record RecoveryCycleResult(
            int candidatesDetected,
            int candidatesClaimed,
            int candidatesProcessed,
            int reclaimedLeases,
            int escalatedTransactions
    ) {}
}
