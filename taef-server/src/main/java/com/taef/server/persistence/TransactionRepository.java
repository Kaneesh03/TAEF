package com.taef.server.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface TransactionRepository extends JpaRepository<TransactionEntity, UUID> {

    java.util.Optional<TransactionEntity> findByTransactionIdAndAppId(UUID transactionId, String appId);

    boolean existsByTransactionIdAndAppId(UUID transactionId, String appId);

    List<TransactionEntity> findByAppId(String appId);

    /**
     * Finds IDs of transactions in IN_DOUBT state whose updated_at timestamp is older than
     * the stuck threshold, whose next_retry_at is null or due, and whose retry budget is not exhausted.
     *
     * @param threshold timestamp threshold before which transactions are considered stuck
     * @param now current timestamp for evaluating retry eligibility
     * @param maxAttempts maximum allowed retry attempts
     * @return list of eligible stuck transaction IDs ordered by oldest updated_at first
     */
    @Query(value = "SELECT transaction_id FROM transactions " +
            "WHERE current_state = 'IN_DOUBT' " +
            "  AND updated_at < :threshold " +
            "  AND (next_retry_at IS NULL OR next_retry_at <= :now) " +
            "  AND retry_count < :maxAttempts " +
            "ORDER BY updated_at ASC",
            nativeQuery = true)
    List<UUID> findStuckTransactionIds(@Param("threshold") Instant threshold,
                                       @Param("now") Instant now,
                                       @Param("maxAttempts") int maxAttempts);

    /**
     * Finds IDs of transactions in IN_DOUBT state whose retry attempts have reached or exceeded maxAttempts.
     *
     * @param maxAttempts maximum allowed retry attempts
     * @return list of exhausted transaction IDs ordered by oldest updated_at first
     */
    @Query(value = "SELECT transaction_id FROM transactions " +
            "WHERE current_state = 'IN_DOUBT' " +
            "  AND retry_count >= :maxAttempts " +
            "ORDER BY updated_at ASC",
            nativeQuery = true)
    List<UUID> findExhaustedTransactionIds(@Param("maxAttempts") int maxAttempts);

    /**
     * Atomically claims a stuck IN_DOUBT transaction for recovery, incrementing retry_count
     * and setting the next_retry_at timestamp to prevent concurrent execution.
     *
     * @param transactionId unique transaction identifier
     * @param scheduledNextRetry future timestamp when another retry may be attempted if recovery stalls
     * @param now current timestamp for updated_at
     * @param maxAttempts maximum allowed retry attempts
     * @return 1 if successfully claimed, 0 if raced or no longer eligible
     */
    @Modifying
    @Query(value = "UPDATE transactions " +
            "SET retry_count = retry_count + 1, " +
            "    next_retry_at = :scheduledNextRetry, " +
            "    updated_at = :now " +
            "WHERE transaction_id = :transactionId " +
            "  AND current_state = 'IN_DOUBT' " +
            "  AND (next_retry_at IS NULL OR next_retry_at <= :now) " +
            "  AND retry_count < :maxAttempts",
            nativeQuery = true)
    int claimForRecovery(@Param("transactionId") UUID transactionId,
                         @Param("scheduledNextRetry") Instant scheduledNextRetry,
                         @Param("now") Instant now,
                         @Param("maxAttempts") int maxAttempts);
}
