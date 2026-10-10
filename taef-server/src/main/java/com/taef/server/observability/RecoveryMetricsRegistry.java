package com.taef.server.observability;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Thread-safe, in-memory metrics registry for tracking recovery worker executions,
 * transaction recovery outcomes, retry schedules, and dual housekeeping events.
 *
 * <p>Operational Note: All metrics are maintained in-memory and reset on JVM restart.
 */
@Component
public class RecoveryMetricsRegistry {

    public enum CycleStatus {
        SUCCESS,
        PARTIAL_FAILURE,
        FAILURE
    }

    private final AtomicLong recoveriesAttempted = new AtomicLong(0);
    private final AtomicLong recoveriesCompleted = new AtomicLong(0);
    private final AtomicLong recoveriesCompensated = new AtomicLong(0);
    private final AtomicLong recoveriesEscalated = new AtomicLong(0);
    private final AtomicLong retriesScheduled = new AtomicLong(0);
    private final AtomicLong expiredLeasesReclaimed = new AtomicLong(0);
    private final AtomicLong exhaustedTransactionsEscalated = new AtomicLong(0);

    private final AtomicReference<CycleMetadata> lastCycle = new AtomicReference<>(null);
    private final AtomicReference<Instant> lastSuccessfulCycleTimestamp = new AtomicReference<>(null);

    public void incrementRecoveriesAttempted() {
        recoveriesAttempted.incrementAndGet();
    }

    public void incrementRecoveriesCompleted() {
        recoveriesCompleted.incrementAndGet();
    }

    public void incrementRecoveriesCompensated() {
        recoveriesCompensated.incrementAndGet();
    }

    public void incrementRecoveriesEscalated() {
        recoveriesEscalated.incrementAndGet();
    }

    public void incrementRetriesScheduled() {
        retriesScheduled.incrementAndGet();
    }

    public void recordExpiredLeasesReclaimed(long count) {
        if (count > 0) {
            expiredLeasesReclaimed.addAndGet(count);
        }
    }

    public void recordExhaustedTransactionsEscalated(long count) {
        if (count > 0) {
            exhaustedTransactionsEscalated.addAndGet(count);
        }
    }

    public void recordCycleExecution(int candidatesCount, int successCount, int failureCount, long durationMs) {
        Instant now = Instant.now();
        CycleStatus status;
        if (failureCount == 0) {
            status = CycleStatus.SUCCESS;
            lastSuccessfulCycleTimestamp.set(now);
        } else if (successCount > 0) {
            status = CycleStatus.PARTIAL_FAILURE;
        } else {
            status = CycleStatus.FAILURE;
        }

        lastCycle.set(new CycleMetadata(
                now,
                durationMs,
                status,
                candidatesCount,
                successCount,
                failureCount
        ));
    }

    public RecoveryMetricsSnapshot getSnapshot() {
        CycleMetadata cycle = lastCycle.get();
        return new RecoveryMetricsSnapshot(
                recoveriesAttempted.get(),
                recoveriesCompleted.get(),
                recoveriesCompensated.get(),
                recoveriesEscalated.get(),
                retriesScheduled.get(),
                expiredLeasesReclaimed.get(),
                exhaustedTransactionsEscalated.get(),
                cycle != null ? cycle.timestamp() : null,
                lastSuccessfulCycleTimestamp.get(),
                cycle != null ? cycle.durationMs() : null,
                cycle != null ? cycle.status() : null,
                cycle != null ? cycle.candidatesCount() : 0,
                cycle != null ? cycle.successCount() : 0,
                cycle != null ? cycle.failureCount() : 0,
                Instant.now()
        );
    }

    public void reset() {
        recoveriesAttempted.set(0);
        recoveriesCompleted.set(0);
        recoveriesCompensated.set(0);
        recoveriesEscalated.set(0);
        retriesScheduled.set(0);
        expiredLeasesReclaimed.set(0);
        exhaustedTransactionsEscalated.set(0);
        lastCycle.set(null);
        lastSuccessfulCycleTimestamp.set(null);
    }

    public record CycleMetadata(
            Instant timestamp,
            long durationMs,
            CycleStatus status,
            int candidatesCount,
            int successCount,
            int failureCount
    ) {}

    public record RecoveryMetricsSnapshot(
            long recoveriesAttempted,
            long recoveriesCompleted,
            long recoveriesCompensated,
            long recoveriesEscalated,
            long retriesScheduled,
            long expiredLeasesReclaimed,
            long exhaustedTransactionsEscalated,
            Instant lastCycleTimestamp,
            Instant lastSuccessfulCycleTimestamp,
            Long lastCycleDurationMs,
            CycleStatus lastCycleStatus,
            int lastCycleCandidatesCount,
            int lastCycleSuccessCount,
            int lastCycleFailureCount,
            Instant snapshotTimestamp
    ) {}
}
