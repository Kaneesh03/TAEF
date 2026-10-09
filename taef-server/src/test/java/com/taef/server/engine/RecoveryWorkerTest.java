package com.taef.server.engine;

import com.taef.core.engine.ResourceManager;
import com.taef.core.model.TransactionState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class RecoveryWorkerTest {

    private StubStuckTransactionDetector detector;
    private StubAutonomousRecoveryPipeline pipeline;
    private StubResourceManager resourceManager;

    @BeforeEach
    void setUp() {
        detector = new StubStuckTransactionDetector();
        pipeline = new StubAutonomousRecoveryPipeline();
        resourceManager = new StubResourceManager();
    }

    @Test
    @DisplayName("Batch Sizing: Strictly caps candidate processing at batchSize to prevent runaway claiming")
    void runRecoveryCycle_enforcesBatchSizeLimit() {
        List<UUID> fifteenIds = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            fifteenIds.add(UUID.randomUUID());
        }
        detector.stuckIds = fifteenIds;

        RecoveryWorker worker = new RecoveryWorker(detector, pipeline, resourceManager, true, 10);

        RecoveryWorker.RecoveryCycleResult result = worker.runRecoveryCycle();

        assertThat(result.candidatesDetected()).isEqualTo(15);
        assertThat(result.candidatesClaimed()).isEqualTo(10);
        assertThat(result.candidatesProcessed()).isEqualTo(10);
        assertThat(detector.claimedIds).hasSize(10);
        assertThat(pipeline.processedIds).hasSize(10);
    }

    @Test
    @DisplayName("Housekeeping Error Isolation: Exception in lease reclamation does not abort candidate recovery")
    void runRecoveryCycle_isolatesHousekeepingErrors() {
        resourceManager.throwExceptionOnReclaim = true;

        UUID txId = UUID.randomUUID();
        detector.stuckIds = List.of(txId);

        RecoveryWorker worker = new RecoveryWorker(detector, pipeline, resourceManager, true, 10);

        RecoveryWorker.RecoveryCycleResult result = worker.runRecoveryCycle();

        assertThat(result.reclaimedLeases()).isEqualTo(0);
        assertThat(result.candidatesDetected()).isEqualTo(1);
        assertThat(result.candidatesClaimed()).isEqualTo(1);
        assertThat(result.candidatesProcessed()).isEqualTo(1);
        assertThat(pipeline.processedIds).containsExactly(txId.toString());
    }

    @Test
    @DisplayName("Candidate Error Isolation: Failure on one candidate does not abort subsequent candidates")
    void runRecoveryCycle_isolatesCandidateErrors() {
        UUID failingTxId = UUID.randomUUID();
        UUID healthyTxId = UUID.randomUUID();

        detector.stuckIds = List.of(failingTxId, healthyTxId);
        pipeline.failOnTxId = failingTxId.toString();

        RecoveryWorker worker = new RecoveryWorker(detector, pipeline, resourceManager, true, 10);

        RecoveryWorker.RecoveryCycleResult result = worker.runRecoveryCycle();

        assertThat(result.candidatesDetected()).isEqualTo(2);
        assertThat(result.candidatesClaimed()).isEqualTo(2);
        assertThat(result.candidatesProcessed()).isEqualTo(1);
        assertThat(pipeline.processedIds).containsExactly(healthyTxId.toString());
    }

    @Test
    @DisplayName("Claim Exclusivity: Candidates that cannot be claimed are safely skipped")
    void runRecoveryCycle_skipsUnclaimedCandidates() {
        UUID racedTxId = UUID.randomUUID();
        UUID winTxId = UUID.randomUUID();

        detector.stuckIds = List.of(racedTxId, winTxId);
        detector.unclaimableIds.add(racedTxId);

        RecoveryWorker worker = new RecoveryWorker(detector, pipeline, resourceManager, true, 10);

        RecoveryWorker.RecoveryCycleResult result = worker.runRecoveryCycle();

        assertThat(result.candidatesDetected()).isEqualTo(2);
        assertThat(result.candidatesClaimed()).isEqualTo(1);
        assertThat(result.candidatesProcessed()).isEqualTo(1);
        assertThat(pipeline.processedIds).containsExactly(winTxId.toString());
    }

    @Test
    @DisplayName("Scheduled Gating: scheduledSweep returns immediately when worker is disabled")
    void scheduledSweep_doesNotRunWhenDisabled() {
        detector.stuckIds = List.of(UUID.randomUUID());

        RecoveryWorker worker = new RecoveryWorker(detector, pipeline, resourceManager, false, 10);

        worker.scheduledSweep();

        assertThat(detector.detectCalled).isFalse();
        assertThat(pipeline.processedIds).isEmpty();
    }

    // --- Lightweight test doubles ---

    static class StubStuckTransactionDetector extends StuckTransactionDetector {
        List<UUID> stuckIds = Collections.emptyList();
        Set<UUID> unclaimableIds = new HashSet<>();
        List<UUID> claimedIds = new ArrayList<>();
        boolean detectCalled = false;
        int escalateCount = 0;

        StubStuckTransactionDetector() {
            super(null, null, null, Duration.ofSeconds(30));
        }

        @Override
        public List<UUID> detectStuckTransactions() {
            detectCalled = true;
            return stuckIds;
        }

        @Override
        public boolean claimAndScheduleRetry(UUID transactionId) {
            if (unclaimableIds.contains(transactionId)) {
                return false;
            }
            claimedIds.add(transactionId);
            return true;
        }

        @Override
        public int escalateExhaustedTransactions() {
            escalateCount++;
            return 0;
        }
    }

    static class StubAutonomousRecoveryPipeline extends AutonomousRecoveryPipeline {
        List<String> processedIds = new ArrayList<>();
        String failOnTxId = null;

        StubAutonomousRecoveryPipeline() {
            super();
        }

        @Override
        public RecoveryPipelineResult processTransaction(String transactionId) {
            if (Objects.equals(transactionId, failOnTxId)) {
                throw new RuntimeException("Simulated candidate failure for " + transactionId);
            }
            processedIds.add(transactionId);
            return new RecoveryPipelineResult(
                    transactionId,
                    TransactionState.IN_DOUBT,
                    TransactionState.COMPLETED,
                    null,
                    null,
                    null,
                    true,
                    "Completed"
            );
        }
    }

    static class StubResourceManager implements ResourceManager {
        boolean throwExceptionOnReclaim = false;
        int reclaimCount = 0;

        @Override
        public void reserve(String resourceId, String transactionId) {}

        @Override
        public void reserve(String resourceId, String transactionId, Duration leaseTtl) {}

        @Override
        public boolean renewLease(String resourceId, String transactionId, Duration additionalTtl) {
            return true;
        }

        @Override
        public int reclaimExpired() {
            if (throwExceptionOnReclaim) {
                throw new RuntimeException("Simulated lease reclamation DB lock timeout");
            }
            reclaimCount++;
            return 2;
        }

        @Override
        public void commit(String resourceId, String transactionId) {}

        @Override
        public void release(String resourceId, String transactionId) {}
    }
}
