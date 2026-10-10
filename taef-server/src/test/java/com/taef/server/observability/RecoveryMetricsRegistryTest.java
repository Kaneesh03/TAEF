package com.taef.server.observability;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class RecoveryMetricsRegistryTest {

    private RecoveryMetricsRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new RecoveryMetricsRegistry();
    }

    @Test
    @DisplayName("Initial state has zero counters, null timestamps, and empty cycle metadata")
    void initialState_allZeros() {
        RecoveryMetricsRegistry.RecoveryMetricsSnapshot snapshot = registry.getSnapshot();

        assertThat(snapshot.recoveriesAttempted()).isEqualTo(0);
        assertThat(snapshot.recoveriesCompleted()).isEqualTo(0);
        assertThat(snapshot.recoveriesCompensated()).isEqualTo(0);
        assertThat(snapshot.recoveriesEscalated()).isEqualTo(0);
        assertThat(snapshot.retriesScheduled()).isEqualTo(0);
        assertThat(snapshot.expiredLeasesReclaimed()).isEqualTo(0);
        assertThat(snapshot.exhaustedTransactionsEscalated()).isEqualTo(0);
        assertThat(snapshot.lastCycleTimestamp()).isNull();
        assertThat(snapshot.lastSuccessfulCycleTimestamp()).isNull();
        assertThat(snapshot.lastCycleDurationMs()).isNull();
        assertThat(snapshot.lastCycleStatus()).isNull();
        assertThat(snapshot.lastCycleCandidatesCount()).isEqualTo(0);
        assertThat(snapshot.lastCycleSuccessCount()).isEqualTo(0);
        assertThat(snapshot.lastCycleFailureCount()).isEqualTo(0);
        assertThat(snapshot.snapshotTimestamp()).isNotNull();
    }

    @Test
    @DisplayName("Increment methods update counters accurately")
    void incrementCounters_updatesValues() {
        registry.incrementRecoveriesAttempted();
        registry.incrementRecoveriesAttempted();
        registry.incrementRecoveriesCompleted();
        registry.incrementRecoveriesCompensated();
        registry.incrementRecoveriesEscalated();
        registry.incrementRetriesScheduled();
        registry.recordExpiredLeasesReclaimed(5);
        registry.recordExhaustedTransactionsEscalated(3);

        RecoveryMetricsRegistry.RecoveryMetricsSnapshot snapshot = registry.getSnapshot();

        assertThat(snapshot.recoveriesAttempted()).isEqualTo(2);
        assertThat(snapshot.recoveriesCompleted()).isEqualTo(1);
        assertThat(snapshot.recoveriesCompensated()).isEqualTo(1);
        assertThat(snapshot.recoveriesEscalated()).isEqualTo(1);
        assertThat(snapshot.retriesScheduled()).isEqualTo(1);
        assertThat(snapshot.expiredLeasesReclaimed()).isEqualTo(5);
        assertThat(snapshot.exhaustedTransactionsEscalated()).isEqualTo(3);
    }

    @Test
    @DisplayName("Thread-safety: Concurrent increments across multiple threads remain consistent")
    void concurrentIncrements_threadSafe() throws InterruptedException {
        int threads = 10;
        int incrementsPerThread = 100;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    for (int j = 0; j < incrementsPerThread; j++) {
                        registry.incrementRecoveriesAttempted();
                        registry.incrementRecoveriesCompleted();
                        registry.incrementRetriesScheduled();
                        registry.recordExpiredLeasesReclaimed(1);
                    }
                } catch (InterruptedException ignored) {
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        boolean completed = doneLatch.await(5, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(completed).isTrue();
        RecoveryMetricsRegistry.RecoveryMetricsSnapshot snapshot = registry.getSnapshot();
        assertThat(snapshot.recoveriesAttempted()).isEqualTo(threads * incrementsPerThread);
        assertThat(snapshot.recoveriesCompleted()).isEqualTo(threads * incrementsPerThread);
        assertThat(snapshot.retriesScheduled()).isEqualTo(threads * incrementsPerThread);
        assertThat(snapshot.expiredLeasesReclaimed()).isEqualTo(threads * incrementsPerThread);
    }

    @Test
    @DisplayName("Cycle execution status: SUCCESS when failureCount is 0, updates lastSuccessfulCycleTimestamp")
    void recordCycleExecution_success() {
        registry.recordCycleExecution(5, 5, 0, 120);

        RecoveryMetricsRegistry.RecoveryMetricsSnapshot snapshot = registry.getSnapshot();
        assertThat(snapshot.lastCycleStatus()).isEqualTo(RecoveryMetricsRegistry.CycleStatus.SUCCESS);
        assertThat(snapshot.lastCycleCandidatesCount()).isEqualTo(5);
        assertThat(snapshot.lastCycleSuccessCount()).isEqualTo(5);
        assertThat(snapshot.lastCycleFailureCount()).isEqualTo(0);
        assertThat(snapshot.lastCycleDurationMs()).isEqualTo(120);
        assertThat(snapshot.lastCycleTimestamp()).isNotNull();
        assertThat(snapshot.lastSuccessfulCycleTimestamp()).isNotNull();
        assertThat(snapshot.lastSuccessfulCycleTimestamp()).isEqualTo(snapshot.lastCycleTimestamp());
    }

    @Test
    @DisplayName("Cycle execution status: PARTIAL_FAILURE when both successes and failures occur")
    void recordCycleExecution_partialFailure() {
        registry.recordCycleExecution(5, 5, 0, 100);
        Instant firstSuccessTimestamp = registry.getSnapshot().lastSuccessfulCycleTimestamp();

        registry.recordCycleExecution(5, 3, 2, 200);

        RecoveryMetricsRegistry.RecoveryMetricsSnapshot snapshot = registry.getSnapshot();
        assertThat(snapshot.lastCycleStatus()).isEqualTo(RecoveryMetricsRegistry.CycleStatus.PARTIAL_FAILURE);
        assertThat(snapshot.lastCycleCandidatesCount()).isEqualTo(5);
        assertThat(snapshot.lastCycleSuccessCount()).isEqualTo(3);
        assertThat(snapshot.lastCycleFailureCount()).isEqualTo(2);
        assertThat(snapshot.lastCycleDurationMs()).isEqualTo(200);
        // lastSuccessfulCycleTimestamp remains from previous success
        assertThat(snapshot.lastSuccessfulCycleTimestamp()).isEqualTo(firstSuccessTimestamp);
    }

    @Test
    @DisplayName("Cycle execution status: FAILURE when all candidates fail")
    void recordCycleExecution_failure() {
        registry.recordCycleExecution(3, 0, 3, 150);

        RecoveryMetricsRegistry.RecoveryMetricsSnapshot snapshot = registry.getSnapshot();
        assertThat(snapshot.lastCycleStatus()).isEqualTo(RecoveryMetricsRegistry.CycleStatus.FAILURE);
        assertThat(snapshot.lastCycleCandidatesCount()).isEqualTo(3);
        assertThat(snapshot.lastCycleSuccessCount()).isEqualTo(0);
        assertThat(snapshot.lastCycleFailureCount()).isEqualTo(3);
        assertThat(snapshot.lastSuccessfulCycleTimestamp()).isNull();
    }

    @Test
    @DisplayName("Reset clears all counters and cycle metadata")
    void reset_clearsAll() {
        registry.incrementRecoveriesAttempted();
        registry.incrementRecoveriesCompleted();
        registry.recordCycleExecution(1, 1, 0, 50);

        registry.reset();
        RecoveryMetricsRegistry.RecoveryMetricsSnapshot snapshot = registry.getSnapshot();

        assertThat(snapshot.recoveriesAttempted()).isEqualTo(0);
        assertThat(snapshot.recoveriesCompleted()).isEqualTo(0);
        assertThat(snapshot.lastCycleStatus()).isNull();
        assertThat(snapshot.lastCycleTimestamp()).isNull();
    }
}
