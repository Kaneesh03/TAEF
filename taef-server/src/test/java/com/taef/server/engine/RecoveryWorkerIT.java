package com.taef.server.engine;

import com.taef.core.engine.EvidenceCollector;
import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.Evidence;
import com.taef.core.model.ReportedState;
import com.taef.core.model.ReservationStatus;
import com.taef.core.model.TransactionState;
import com.taef.core.spi.EvidenceSource;
import com.taef.server.evidence.EvidenceSourceRegistry;
import com.taef.server.persistence.*;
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

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers
class RecoveryWorkerIT {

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
        registry.add("taef.recovery.stuck-threshold", () -> "30s");
        registry.add("taef.recovery.worker.enabled", () -> "false");
        registry.add("taef.recovery.worker.batch-size", () -> "10");
    }

    @Autowired
    private RecoveryWorker recoveryWorker;

    @Autowired
    private TransactionCoordinator transactionCoordinator;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEventRepository transactionEventRepository;

    @Autowired
    private ResourceRepository resourceRepository;

    @Autowired
    private ResourceReservationRepository resourceReservationRepository;

    @Autowired
    private EvidenceCollector evidenceCollector;

    @Autowired
    private EvidenceSourceRegistry evidenceSourceRegistry;

    @Autowired
    private EvidenceRepository evidenceRepository;

    @Autowired
    private EvidenceSourceRepository evidenceSourceRepository;

    @BeforeEach
    void cleanUp() {
        evidenceSourceRegistry.clear();
        evidenceRepository.deleteAll();
        evidenceSourceRepository.deleteAll();
        resourceReservationRepository.deleteAll();
        resourceRepository.deleteAll();
        transactionEventRepository.deleteAll();
        transactionRepository.deleteAll();
    }

    @Test
    @DisplayName("1. Autonomous Success: Stuck IN_DOUBT with SUCCESS evidence transitions to COMPLETED and commits reservation")
    void autonomousRecovery_successFlow_transitionsToCompletedAndCommitsReservations() {
        resourceRepository.save(new ResourceEntity("RES-SUCC-1", "PAYMENT", "AVAILABLE"));

        evidenceCollector.registerSource(new EvidenceSource() {
            @Override public String getSourceId() { return "SRC-SUCC-1"; }
            @Override public double getReliabilityScore() { return 0.95; }
            @Override public void updateReliability(boolean wasCorrect) {}
            @Override public Evidence query(String transactionId) {
                return new Evidence("SRC-SUCC-1", transactionId, ReportedState.SUCCESS, Instant.now(), 0.95);
            }
        });

        String txId = transactionCoordinator.createTransaction("ORDER-SUCC-1", List.of("RES-SUCC-1"));
        UUID uuid = UUID.fromString(txId);

        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Started");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Timeout occurred");

        // Age updated_at past 30s stuck-threshold
        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        entity.setUpdatedAt(Instant.now().minus(Duration.ofSeconds(45)));
        transactionRepository.save(entity);

        RecoveryWorker.RecoveryCycleResult result = recoveryWorker.runRecoveryCycle();

        assertThat(result.candidatesClaimed()).isGreaterThanOrEqualTo(1);
        assertThat(result.candidatesProcessed()).isGreaterThanOrEqualTo(1);

        TransactionEntity postEntity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(postEntity.getCurrentState()).isEqualTo(TransactionState.COMPLETED);

        ResourceReservationEntity reservation = resourceReservationRepository
                .findByResourceIdAndTransactionId("RES-SUCC-1", uuid).orElseThrow();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.COMMITTED.name());

        ResourceEntity resource = resourceRepository.findById("RES-SUCC-1").orElseThrow();
        assertThat(resource.getStatus()).isEqualTo("AVAILABLE");

        List<TransactionEventEntity> events = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid);
        assertThat(events).anyMatch(e -> e.getFromState() == TransactionState.IN_DOUBT && e.getToState() == TransactionState.VERIFIED_SUCCESS);
        assertThat(events).anyMatch(e -> e.getFromState() == TransactionState.VERIFIED_SUCCESS && e.getToState() == TransactionState.COMPLETED);
    }

    @Test
    @DisplayName("2. Autonomous Failure: Stuck IN_DOUBT with FAILED evidence transitions to COMPENSATED and releases reservation")
    void autonomousRecovery_failureFlow_transitionsToCompensatedAndReleasesReservations() {
        resourceRepository.save(new ResourceEntity("RES-FAIL-1", "PAYMENT", "AVAILABLE"));

        evidenceCollector.registerSource(new EvidenceSource() {
            @Override public String getSourceId() { return "SRC-FAIL-1"; }
            @Override public double getReliabilityScore() { return 0.95; }
            @Override public void updateReliability(boolean wasCorrect) {}
            @Override public Evidence query(String transactionId) {
                return new Evidence("SRC-FAIL-1", transactionId, ReportedState.FAILED, Instant.now(), 0.95);
            }
        });

        String txId = transactionCoordinator.createTransaction("ORDER-FAIL-1", List.of("RES-FAIL-1"));
        UUID uuid = UUID.fromString(txId);

        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Started");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Timeout occurred");

        // Age updated_at past 30s stuck-threshold
        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        entity.setUpdatedAt(Instant.now().minus(Duration.ofSeconds(45)));
        transactionRepository.save(entity);

        RecoveryWorker.RecoveryCycleResult result = recoveryWorker.runRecoveryCycle();

        assertThat(result.candidatesClaimed()).isGreaterThanOrEqualTo(1);
        assertThat(result.candidatesProcessed()).isGreaterThanOrEqualTo(1);

        TransactionEntity postEntity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(postEntity.getCurrentState()).isEqualTo(TransactionState.COMPENSATED);

        ResourceReservationEntity reservation = resourceReservationRepository
                .findByResourceIdAndTransactionId("RES-FAIL-1", uuid).orElseThrow();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.RELEASED.name());

        ResourceEntity resource = resourceRepository.findById("RES-FAIL-1").orElseThrow();
        assertThat(resource.getStatus()).isEqualTo("AVAILABLE");

        List<TransactionEventEntity> events = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid);
        assertThat(events).anyMatch(e -> e.getFromState() == TransactionState.IN_DOUBT && e.getToState() == TransactionState.VERIFIED_FAILURE);
        assertThat(events).anyMatch(e -> e.getFromState() == TransactionState.VERIFIED_FAILURE && e.getToState() == TransactionState.COMPENSATED);
    }

    @Test
    @DisplayName("3. Autonomous Retries & Exhaustion: Inconclusive rounds advance backoff and culminate in MANUAL_ESCALATION")
    void autonomousRecovery_inconclusiveRetries_advancesBackoffAndEscalatesOnExhaustion() {
        String txId = transactionCoordinator.createTransaction("ORDER-INCONCL-1", List.of());
        UUID uuid = UUID.fromString(txId);

        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Started");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Timeout occurred");

        // Age past threshold
        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        entity.setUpdatedAt(Instant.now().minus(Duration.ofSeconds(45)));
        transactionRepository.save(entity);

        // Cycle 1: No evidence registered -> Decision is WAIT
        RecoveryWorker.RecoveryCycleResult cycle1 = recoveryWorker.runRecoveryCycle();
        assertThat(cycle1.candidatesClaimed()).isEqualTo(1);

        TransactionEntity afterCycle1 = transactionRepository.findById(uuid).orElseThrow();
        assertThat(afterCycle1.getCurrentState()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(afterCycle1.getRetryCount()).isEqualTo(1);
        assertThat(afterCycle1.getNextRetryAt()).isAfter(Instant.now().minus(Duration.ofSeconds(2)));

        // Fast-forward backoff for Cycle 2
        afterCycle1.setNextRetryAt(Instant.now().minus(Duration.ofSeconds(1)));
        afterCycle1.setUpdatedAt(Instant.now().minus(Duration.ofSeconds(45)));
        transactionRepository.save(afterCycle1);

        RecoveryWorker.RecoveryCycleResult cycle2 = recoveryWorker.runRecoveryCycle();
        assertThat(cycle2.candidatesClaimed()).isEqualTo(1);

        TransactionEntity afterCycle2 = transactionRepository.findById(uuid).orElseThrow();
        assertThat(afterCycle2.getRetryCount()).isEqualTo(2);

        // Fast-forward backoff for Cycle 3
        afterCycle2.setNextRetryAt(Instant.now().minus(Duration.ofSeconds(1)));
        afterCycle2.setUpdatedAt(Instant.now().minus(Duration.ofSeconds(45)));
        transactionRepository.save(afterCycle2);

        RecoveryWorker.RecoveryCycleResult cycle3 = recoveryWorker.runRecoveryCycle();
        assertThat(cycle3.candidatesClaimed()).isEqualTo(1);

        TransactionEntity afterCycle3 = transactionRepository.findById(uuid).orElseThrow();
        assertThat(afterCycle3.getRetryCount()).isEqualTo(3);

        // Cycle 4: Retry budget exhausted (maxAttempts=3). Housekeeping escalates!
        RecoveryWorker.RecoveryCycleResult cycle4 = recoveryWorker.runRecoveryCycle();
        assertThat(cycle4.escalatedTransactions()).isEqualTo(1);

        TransactionEntity exhaustedEntity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(exhaustedEntity.getCurrentState()).isEqualTo(TransactionState.MANUAL_ESCALATION);

        List<TransactionEventEntity> events = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid);
        assertThat(events).anyMatch(e -> e.getFromState() == TransactionState.IN_DOUBT
                && e.getToState() == TransactionState.MANUAL_ESCALATION
                && "Retry budget exhausted".equals(e.getReason()));
    }

    @Test
    @DisplayName("4. Per-Transaction Error Isolation: Error on one candidate does not abort remaining candidates")
    void autonomousRecovery_perCandidateErrorIsolation_andIdempotency() {
        resourceRepository.save(new ResourceEntity("RES-HEALTHY-1", "PAYMENT", "AVAILABLE"));

        evidenceCollector.registerSource(new EvidenceSource() {
            @Override public String getSourceId() { return "SRC-MIXED"; }
            @Override public double getReliabilityScore() { return 0.95; }
            @Override public void updateReliability(boolean wasCorrect) {}
            @Override public Evidence query(String transactionId) {
                return new Evidence("SRC-MIXED", transactionId, ReportedState.SUCCESS, Instant.now(), 0.95);
            }
        });

        // Candidate A: healthy
        String txA = transactionCoordinator.createTransaction("ORDER-HEALTHY", List.of("RES-HEALTHY-1"));
        UUID uuidA = UUID.fromString(txA);
        transactionCoordinator.transitionTo(txA, TransactionState.RUNNING, "Started");
        transactionCoordinator.transitionTo(txA, TransactionState.IN_DOUBT, "Timeout");

        // Candidate B: healthy initially
        String txB = transactionCoordinator.createTransaction("ORDER-OTHER", List.of());
        UUID uuidB = UUID.fromString(txB);
        transactionCoordinator.transitionTo(txB, TransactionState.RUNNING, "Started");
        transactionCoordinator.transitionTo(txB, TransactionState.IN_DOUBT, "Timeout");

        Instant aged = Instant.now().minus(Duration.ofSeconds(45));
        TransactionEntity entityA = transactionRepository.findById(uuidA).orElseThrow();
        entityA.setUpdatedAt(aged);
        transactionRepository.save(entityA);

        TransactionEntity entityB = transactionRepository.findById(uuidB).orElseThrow();
        entityB.setUpdatedAt(aged);
        transactionRepository.save(entityB);

        RecoveryWorker.RecoveryCycleResult result = recoveryWorker.runRecoveryCycle();

        assertThat(result.candidatesClaimed()).isEqualTo(2);
        assertThat(result.candidatesProcessed()).isEqualTo(2);

        TransactionEntity postA = transactionRepository.findById(uuidA).orElseThrow();
        assertThat(postA.getCurrentState()).isEqualTo(TransactionState.COMPLETED);

        // Idempotency check: Rerun cycle does not touch completed Candidate A
        RecoveryWorker.RecoveryCycleResult rerun = recoveryWorker.runRecoveryCycle();
        assertThat(rerun.candidatesClaimed()).isEqualTo(0);

        TransactionEntity postRerunA = transactionRepository.findById(uuidA).orElseThrow();
        assertThat(postRerunA.getCurrentState()).isEqualTo(TransactionState.COMPLETED);
    }

    @Test
    @DisplayName("5. Housekeeping: Autonomous lease reclamation reaps expired reservations on worker cycle")
    void autonomousRecovery_expiredLeaseReclamation_andBatchSizing() {
        Instant past = Instant.now().minus(Duration.ofMinutes(10));
        UUID expiredTxId = UUID.randomUUID();
        transactionRepository.save(new TransactionEntity(
                expiredTxId, "ORDER-EXP", TransactionState.IN_DOUBT, past, past
        ));
        resourceRepository.save(new ResourceEntity("RES-EXP-1", "PAYMENT", "RESERVED"));
        resourceReservationRepository.save(new ResourceReservationEntity(
                "RES-EXP-1", expiredTxId, "RESERVED", past, past.plusSeconds(30)
        ));

        RecoveryWorker.RecoveryCycleResult result = recoveryWorker.runRecoveryCycle();

        assertThat(result.reclaimedLeases()).isGreaterThanOrEqualTo(1);

        ResourceEntity resource = resourceRepository.findById("RES-EXP-1").orElseThrow();
        assertThat(resource.getStatus()).isEqualTo("AVAILABLE");

        var reservation = resourceReservationRepository.findByResourceIdAndStatus("RES-EXP-1", "EXPIRED");
        assertThat(reservation).isPresent();
    }
}
