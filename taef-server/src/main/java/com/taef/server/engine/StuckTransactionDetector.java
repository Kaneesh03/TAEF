package com.taef.server.engine;

import com.taef.core.engine.RecoveryRetryPolicy;
import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.TransactionState;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Service for detecting stuck in-doubt transactions, managing retry scheduling
 * with concurrency-safe atomic candidate claiming, and escalating exhausted transactions.
 */
@Service
public class StuckTransactionDetector {

    private static final Logger log = LoggerFactory.getLogger(StuckTransactionDetector.class);

    private final TransactionRepository transactionRepository;
    private final TransactionCoordinator transactionCoordinator;
    private final RecoveryRetryPolicy recoveryRetryPolicy;
    private final Duration stuckThreshold;

    public StuckTransactionDetector(TransactionRepository transactionRepository,
                                    TransactionCoordinator transactionCoordinator,
                                    RecoveryRetryPolicy recoveryRetryPolicy,
                                    @Value("${taef.recovery.stuck-threshold:30s}") Duration stuckThreshold) {
        this.transactionRepository = transactionRepository;
        this.transactionCoordinator = transactionCoordinator;
        this.recoveryRetryPolicy = recoveryRetryPolicy;
        this.stuckThreshold = stuckThreshold != null ? stuckThreshold : Duration.ofSeconds(30);
    }

    /**
     * Initial IN_DOUBT detection uses updated_at. A scheduled retry uses next_retry_at in place of
     * the configured stuck threshold. Both respect the retry budget.
     *
     * @return list of stuck transaction IDs
     */
    @Transactional(readOnly = true)
    public List<UUID> detectStuckTransactions() {
        Instant now = Instant.now();
        Instant threshold = now.minus(stuckThreshold);
        return transactionRepository.findStuckTransactionIds(threshold, now, recoveryRetryPolicy.getMaxAttempts());
    }

    /**
     * Atomically claims a stuck transaction for a recovery attempt, incrementing its retry count
     * and scheduling the next_retry_at timestamp according to the exponential backoff policy.
     *
     * @param transactionId unique transaction identifier
     * @return true if successfully claimed, false if raced by another worker or not eligible
     */
    @Transactional
    public boolean claimAndScheduleRetry(UUID transactionId) {
        Objects.requireNonNull(transactionId, "transactionId must not be null");

        Optional<TransactionEntity> entityOpt = transactionRepository.findById(transactionId);
        if (entityOpt.isEmpty()) {
            return false;
        }

        TransactionEntity entity = entityOpt.get();
        if (entity.getCurrentState() != TransactionState.IN_DOUBT) {
            return false;
        }

        int currentAttempts = entity.getRetryCount();
        if (!recoveryRetryPolicy.canRetry(currentAttempts)) {
            return false;
        }

        Duration backoff = recoveryRetryPolicy.computeBackoff(currentAttempts);
        Instant now = Instant.now();
        Instant scheduledNextRetry = now.plus(backoff);

        int updated = transactionRepository.claimForRecovery(
                transactionId,
                scheduledNextRetry,
                now,
                recoveryRetryPolicy.getMaxAttempts()
        );

        return updated > 0;
    }

    /**
     * Finds IN_DOUBT transactions whose retry attempts have reached or exceeded maxAttempts,
     * and transitions each one to MANUAL_ESCALATION with reason "Retry budget exhausted".
     *
     * @return count of escalated transactions
     */
    @Transactional
    public int escalateExhaustedTransactions() {
        List<UUID> exhaustedIds = transactionRepository.findExhaustedTransactionIds(recoveryRetryPolicy.getMaxAttempts());
        int count = 0;
        for (UUID txId : exhaustedIds) {
            try {
                var tx = transactionRepository.lockForRecovery(txId).orElse(null);
                if (tx == null || tx.getCurrentState() != TransactionState.IN_DOUBT
                        || recoveryRetryPolicy.canRetry(tx.getRetryCount())) continue;
                transactionCoordinator.transitionTo(
                        txId.toString(),
                        TransactionState.MANUAL_ESCALATION,
                        "Retry budget exhausted"
                );
                count++;
                log.warn("Escalated transaction {} to MANUAL_ESCALATION due to exhausted retry budget", txId);
            } catch (Exception e) {
                log.error("Failed to escalate transaction {}: {}", txId, e.getMessage(), e);
            }
        }
        return count;
    }

    public Duration getStuckThreshold() {
        return stuckThreshold;
    }

    public RecoveryRetryPolicy getRecoveryRetryPolicy() {
        return recoveryRetryPolicy;
    }
}
