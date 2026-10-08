package com.taef.server.engine;

import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.TransactionState;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionEventEntity;
import com.taef.server.persistence.TransactionEventRepository;
import com.taef.server.persistence.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers
class StuckTransactionDetectorIT {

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
    }

    @Autowired
    private StuckTransactionDetector stuckTransactionDetector;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEventRepository transactionEventRepository;

    @Autowired
    private TransactionCoordinator transactionCoordinator;

    @BeforeEach
    void cleanUp() {
        transactionEventRepository.deleteAll();
        transactionRepository.deleteAll();
    }

    private TransactionEntity createTransaction(String orderId, TransactionState state, Instant updatedAt, int retryCount, Instant nextRetryAt) {
        UUID txId = UUID.randomUUID();
        TransactionEntity tx = new TransactionEntity(
                txId,
                orderId,
                state,
                updatedAt.minusSeconds(10),
                updatedAt,
                retryCount,
                nextRetryAt
        );
        return transactionRepository.save(tx);
    }

    @Test
    @DisplayName("1. Stuck detection eligibility: finds strictly eligible IN_DOUBT transactions past age threshold")
    void testStuckDetectionEligibility() {
        Instant now = Instant.now();
        Instant backdated = now.minusSeconds(60);

        // 1. Eligible: IN_DOUBT, backdated > 30s, nextRetryAt null, retryCount 0
        TransactionEntity eligible = createTransaction("ORD-ELIGIBLE", TransactionState.IN_DOUBT, backdated, 0, null);

        // 2. Recent: IN_DOUBT, updated recently (< 30s)
        createTransaction("ORD-RECENT", TransactionState.IN_DOUBT, now, 0, null);

        // 3. Future scheduled: IN_DOUBT, backdated, but nextRetryAt > now
        createTransaction("ORD-FUTURE", TransactionState.IN_DOUBT, backdated, 1, now.plusSeconds(60));

        // 4. Non-IN_DOUBT states
        createTransaction("ORD-RUNNING", TransactionState.RUNNING, backdated, 0, null);
        createTransaction("ORD-RECOVERY-REQ", TransactionState.RECOVERY_REQUIRED, backdated, 0, null);
        createTransaction("ORD-COMPLETED", TransactionState.COMPLETED, backdated, 0, null);
        createTransaction("ORD-COMPENSATED", TransactionState.COMPENSATED, backdated, 0, null);

        // 5. Exhausted retries (retryCount >= 3)
        createTransaction("ORD-EXHAUSTED", TransactionState.IN_DOUBT, backdated, 3, null);

        List<UUID> detected = stuckTransactionDetector.detectStuckTransactions();

        assertThat(detected)
                .hasSize(1)
                .containsExactly(eligible.getTransactionId());
    }

    @Test
    @DisplayName("2. Atomic claim and backoff scheduling: increments retry_count and sets next_retry_at")
    void testAtomicClaimAndBackoffScheduling() {
        Instant backdated = Instant.now().minusSeconds(60);
        TransactionEntity tx = createTransaction("ORD-CLAIM", TransactionState.IN_DOUBT, backdated, 0, null);

        boolean claimed = stuckTransactionDetector.claimAndScheduleRetry(tx.getTransactionId());
        assertThat(claimed).isTrue();

        TransactionEntity updated = transactionRepository.findById(tx.getTransactionId()).orElseThrow();
        assertThat(updated.getRetryCount()).isEqualTo(1);
        assertThat(updated.getNextRetryAt()).isAfter(Instant.now());
        assertThat(updated.getNextRetryAt()).isBefore(Instant.now().plusSeconds(5));

        // Immediately after claim, transaction is no longer considered stuck
        List<UUID> stuck = stuckTransactionDetector.detectStuckTransactions();
        assertThat(stuck).doesNotContain(tx.getTransactionId());
    }

    @Test
    @DisplayName("3. Concurrent claim exclusivity: two concurrent threads race to claim same candidate; exactly one succeeds")
    void testConcurrentClaimExclusivity() throws Exception {
        Instant backdated = Instant.now().minusSeconds(60);
        TransactionEntity tx = createTransaction("ORD-RACE", TransactionState.IN_DOUBT, backdated, 0, null);
        UUID txId = tx.getTransactionId();

        int threadCount = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failCount = new AtomicInteger(0);

        Callable<Void> task = () -> {
            readyLatch.countDown();
            startLatch.await();
            boolean claimed = stuckTransactionDetector.claimAndScheduleRetry(txId);
            if (claimed) {
                successCount.incrementAndGet();
            } else {
                failCount.incrementAndGet();
            }
            return null;
        };

        Future<Void> f1 = executor.submit(task);
        Future<Void> f2 = executor.submit(task);

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown(); // simultaneous trigger

        f1.get(10, TimeUnit.SECONDS);
        f2.get(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(successCount.get()).isEqualTo(1);
        assertThat(failCount.get()).isEqualTo(1);

        // Verify database state: retry count incremented exactly once
        TransactionEntity updated = transactionRepository.findById(txId).orElseThrow();
        assertThat(updated.getRetryCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("4. Automatic escalation upon retry exhaustion: transitions to MANUAL_ESCALATION with event log")
    void testAutomaticEscalationOnRetryExhaustion() {
        Instant backdated = Instant.now().minusSeconds(60);
        TransactionEntity tx = createTransaction("ORD-EXHAUST-ESCALATE", TransactionState.IN_DOUBT, backdated, 3, null);

        int escalated = stuckTransactionDetector.escalateExhaustedTransactions();
        assertThat(escalated).isEqualTo(1);

        TransactionEntity updated = transactionRepository.findById(tx.getTransactionId()).orElseThrow();
        assertThat(updated.getCurrentState()).isEqualTo(TransactionState.MANUAL_ESCALATION);

        List<TransactionEventEntity> events =
                transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(tx.getTransactionId());
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getFromState()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(events.get(0).getToState()).isEqualTo(TransactionState.MANUAL_ESCALATION);
        assertThat(events.get(0).getReason()).isEqualTo("Retry budget exhausted");
    }

    @Test
    @DisplayName("5. Non-IN_DOUBT transaction cannot be claimed for retry")
    void testClaimRejectsNonInDoubtTransaction() {
        Instant backdated = Instant.now().minusSeconds(60);
        TransactionEntity tx = createTransaction("ORD-RUNNING-CLAIM", TransactionState.RUNNING, backdated, 0, null);

        boolean claimed = stuckTransactionDetector.claimAndScheduleRetry(tx.getTransactionId());
        assertThat(claimed).isFalse();

        TransactionEntity unchanged = transactionRepository.findById(tx.getTransactionId()).orElseThrow();
        assertThat(unchanged.getRetryCount()).isEqualTo(0);
    }
}
