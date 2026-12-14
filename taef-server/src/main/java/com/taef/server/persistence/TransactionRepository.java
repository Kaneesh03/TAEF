package com.taef.server.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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
    interface DeliveryStatus {
        String getParticipantId();
        String getAction();
        int getAttempts();
        Integer getLastHttpStatus();
        Instant getAcknowledgedAt();
    }

    @Query(value = """
            SELECT participant_id AS "participantId", action, attempts,
                   last_http_status AS "lastHttpStatus", acknowledged_at AS "acknowledgedAt"
            FROM recovery_actions WHERE transaction_id=:id ORDER BY participant_id
            """, nativeQuery = true)
    List<DeliveryStatus> deliveryStatus(@Param("id") UUID id);

    java.util.Optional<TransactionEntity> findByTransactionIdAndAppId(UUID transactionId, String appId);

    boolean existsByTransactionIdAndAppId(UUID transactionId, String appId);

    List<TransactionEntity> findByAppId(String appId);

    long countByAppId(String appId);

    @Query(value = "SELECT current_state, count(*) FROM transactions WHERE app_id = :appId GROUP BY current_state", nativeQuery = true)
    List<Object[]> countByStateForApp(@Param("appId") String appId);

    @Query(value = "SELECT * FROM transactions WHERE app_id = :appId " +
            "AND (CAST(:state AS VARCHAR) IS NULL OR current_state = CAST(:state AS VARCHAR)) " +
            "AND (CAST(:search AS VARCHAR) IS NULL OR CAST(transaction_id AS TEXT) ILIKE CONCAT('%', CAST(:search AS VARCHAR), '%') OR order_id ILIKE CONCAT('%', CAST(:search AS VARCHAR), '%')) " +
            "ORDER BY created_at DESC",
            countQuery = "SELECT count(*) FROM transactions WHERE app_id = :appId " +
            "AND (CAST(:state AS VARCHAR) IS NULL OR current_state = CAST(:state AS VARCHAR)) " +
            "AND (CAST(:search AS VARCHAR) IS NULL OR CAST(transaction_id AS TEXT) ILIKE CONCAT('%', CAST(:search AS VARCHAR), '%') OR order_id ILIKE CONCAT('%', CAST(:search AS VARCHAR), '%'))",
            nativeQuery = true)
    Page<TransactionEntity> findTransactions(
            @Param("appId") String appId,
            @Param("state") String state,
            @Param("search") String search,
            Pageable pageable);

    /**
     * Initial attempts use the stuck threshold. Scheduled attempts use only their due date
     * and remaining retry budget.
     *
     * @param threshold timestamp threshold before which transactions are considered stuck
     * @param now current timestamp for evaluating retry eligibility
     * @param maxAttempts maximum allowed retry attempts
     * @return list of eligible stuck transaction IDs ordered by oldest updated_at first
     */
    @Query(value = "SELECT transaction_id FROM transactions " +
            "WHERE current_state = 'IN_DOUBT' " +
            "  AND ((next_retry_at IS NULL AND updated_at < :threshold) OR next_retry_at <= :now) " +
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

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from TransactionEntity t where t.transactionId = :id")
    java.util.Optional<TransactionEntity> lockForRecovery(@Param("id") UUID id);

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
