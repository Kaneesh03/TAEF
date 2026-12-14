package com.taef.server.observability;

import com.taef.core.model.FusionResult;
import com.taef.core.model.RecoveryDecision;
import com.taef.core.model.RecoveryDecisionType;
import com.taef.core.model.ReportedState;
import com.taef.core.model.TransactionState;
import com.taef.server.engine.EvidenceFusionService;
import com.taef.server.engine.RecoveryDecisionService;
import com.taef.server.persistence.EvidenceEntity;
import com.taef.server.persistence.EvidenceRepository;
import com.taef.server.persistence.ResourceReservationEntity;
import com.taef.server.persistence.ResourceReservationRepository;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionEventEntity;
import com.taef.server.persistence.TransactionEventRepository;
import com.taef.server.persistence.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionAuditServiceTest {

    private TransactionRepository transactionRepository;
    private TransactionEventRepository transactionEventRepository;
    private EvidenceRepository evidenceRepository;
    private ResourceReservationRepository reservationRepository;
    private EvidenceFusionService evidenceFusionService;
    private RecoveryDecisionService recoveryDecisionService;

    private TransactionAuditService auditService;

    private TransactionEntity stubTx;
    private List<TransactionEventEntity> stubEvents = new ArrayList<>();
    private List<EvidenceEntity> stubEvidence = new ArrayList<>();
    private List<ResourceReservationEntity> stubReservations = new ArrayList<>();
    private FusionResult stubFusionResult;
    private RecoveryDecision stubDecision;

    @BeforeEach
    void setUp() {
        stubEvents = new ArrayList<>();
        stubEvidence = new ArrayList<>();
        stubReservations = new ArrayList<>();

        // JDK Dynamic Proxy for TransactionRepository
        transactionRepository = (TransactionRepository) Proxy.newProxyInstance(
                TransactionRepository.class.getClassLoader(),
                new Class<?>[]{TransactionRepository.class},
                (proxy, method, args) -> {
                    if ("findById".equals(method.getName())) {
                        UUID requested = (UUID) args[0];
                        if (stubTx != null && stubTx.getTransactionId().equals(requested)) {
                            return Optional.of(stubTx);
                        }
                        return Optional.empty();
                    }
                    if ("existsById".equals(method.getName())) {
                        UUID requested = (UUID) args[0];
                        return stubTx != null && stubTx.getTransactionId().equals(requested);
                    }
                    return null;
                }
        );

        // JDK Dynamic Proxy for TransactionEventRepository
        transactionEventRepository = (TransactionEventRepository) Proxy.newProxyInstance(
                TransactionEventRepository.class.getClassLoader(),
                new Class<?>[]{TransactionEventRepository.class},
                (proxy, method, args) -> {
                    if ("findByTransactionIdOrderByOccurredAtAsc".equals(method.getName())) {
                        return stubEvents;
                    }
                    return Collections.emptyList();
                }
        );

        // JDK Dynamic Proxy for EvidenceRepository
        evidenceRepository = (EvidenceRepository) Proxy.newProxyInstance(
                EvidenceRepository.class.getClassLoader(),
                new Class<?>[]{EvidenceRepository.class},
                (proxy, method, args) -> {
                    if ("findByTransactionIdOrderByCapturedAtAsc".equals(method.getName())) {
                        return stubEvidence;
                    }
                    return Collections.emptyList();
                }
        );

        // JDK Dynamic Proxy for ResourceReservationRepository
        reservationRepository = (ResourceReservationRepository) Proxy.newProxyInstance(
                ResourceReservationRepository.class.getClassLoader(),
                new Class<?>[]{ResourceReservationRepository.class},
                (proxy, method, args) -> {
                    if ("findByTransactionIdOrderByReservedAtAsc".equals(method.getName())) {
                        return stubReservations;
                    }
                    return Collections.emptyList();
                }
        );

        // Subclassed Stubs for Services to avoid ByteBuddy reflection
        evidenceFusionService = new EvidenceFusionService(evidenceRepository, transactionRepository, null) {
            @Override
            public FusionExecutionResult fuseTransactionEvidence(String transactionId) {
                return new FusionExecutionResult(transactionId, stubFusionResult, stubEvidence.size(), null);
            }
        };

        recoveryDecisionService = new RecoveryDecisionService(transactionRepository, evidenceFusionService, null) {
            @Override
            public RecoveryDecision decideSnapshot(EvidenceFusionService.FusionExecutionResult snapshot) {
                assertThat(snapshot.fusionResult()).isSameAs(stubFusionResult);
                return stubDecision;
            }
        };

        auditService = new TransactionAuditService(
                transactionRepository,
                transactionEventRepository,
                evidenceRepository,
                reservationRepository,
                evidenceFusionService,
                recoveryDecisionService
        );
    }

    @Test
    @DisplayName("Non-existent transaction throws NoSuchElementException")
    void buildAuditTimeline_nonExistent_throwsNotFound() {
        stubTx = null;
        String randomId = UUID.randomUUID().toString();

        assertThatThrownBy(() -> auditService.buildAuditTimeline(randomId))
                .isInstanceOf(NoSuchElementException.class)
                .hasMessageContaining("transaction not found");
    }

    @Test
    @DisplayName("Invalid UUID string throws NoSuchElementException")
    void buildAuditTimeline_invalidUuid_throwsNotFound() {
        assertThatThrownBy(() -> auditService.buildAuditTimeline("not-a-uuid"))
                .isInstanceOf(NoSuchElementException.class)
                .hasMessageContaining("transaction not found");
    }

    @Test
    @DisplayName("Transaction without evidence returns derived snapshots as available=false")
    void buildAuditTimeline_noEvidence_snapshotsUnavailable() {
        UUID txId = UUID.randomUUID();
        Instant now = Instant.now();
        stubTx = new TransactionEntity(txId, "ORDER-123", TransactionState.RUNNING, now, now);

        TransactionAuditService.TransactionAuditResponse response = auditService.buildAuditTimeline(txId.toString());

        assertThat(response.transaction().transactionId()).isEqualTo(txId.toString());
        assertThat(response.transaction().orderId()).isEqualTo("ORDER-123");
        assertThat(response.latestFusion().available()).isFalse();
        assertThat(response.latestFusion().message()).contains("No evidence");
        assertThat(response.latestDecision().available()).isFalse();
        assertThat(response.latestDecision().message()).contains("No recovery decision");
        assertThat(response.timeline()).hasSize(1);
        assertThat(response.timeline().get(0).eventType()).isEqualTo("TRANSACTION_CREATED");
    }

    @Test
    @DisplayName("Timeline orders entries chronologically with deterministic tie-breaker priority")
    void buildAuditTimeline_chronologicalOrdering_withTieBreaker() {
        UUID txId = UUID.randomUUID();
        Instant t0 = Instant.parse("2026-10-10T10:00:00Z");
        Instant t1 = Instant.parse("2026-10-10T10:00:01Z");
        Instant t2 = Instant.parse("2026-10-10T10:00:02Z");

        stubTx = new TransactionEntity(txId, "ORDER-999", TransactionState.COMPLETED, t0, t2);

        // Multiple entries sharing the exact same timestamp t1 to test tie-breaker priority
        stubReservations.add(new ResourceReservationEntity("RES_A", txId, "COMMITTED", t1, null));
        stubEvidence.add(new EvidenceEntity(txId, "SIM_PAYMENT", ReportedState.SUCCESS, 0.95, t1));
        stubEvents.add(new TransactionEventEntity(txId, TransactionState.IN_DOUBT, TransactionState.VERIFIED_SUCCESS, "Verified", t1));
        stubEvents.add(new TransactionEventEntity(txId, TransactionState.VERIFIED_SUCCESS, TransactionState.COMPLETED, "Reconciliation committed", t2));

        stubFusionResult = new FusionResult(ReportedState.SUCCESS, 0.95, Map.of(ReportedState.SUCCESS, 0.95, ReportedState.FAILED, 0.05));
        stubDecision = new RecoveryDecision(RecoveryDecisionType.VERIFY_SUCCESS, ReportedState.SUCCESS, 0.95, 0.80, "High confidence commit", false);

        TransactionAuditService.TransactionAuditResponse response = auditService.buildAuditTimeline(txId.toString());

        List<TransactionAuditService.TimelineEntry> timeline = response.timeline();
        assertThat(timeline).hasSize(5);

        // Verification of deterministic tie-breaker at timestamp t1:
        // Priority order: RESOURCE_RESERVED (1) -> EVIDENCE_OBSERVED (2) -> STATE_TRANSITION (3)
        assertThat(timeline.get(0).eventType()).isEqualTo("TRANSACTION_CREATED");
        assertThat(timeline.get(0).timestamp()).isEqualTo(t0);

        assertThat(timeline.get(1).eventType()).isEqualTo("RESOURCE_RESERVED");
        assertThat(timeline.get(1).timestamp()).isEqualTo(t1);

        assertThat(timeline.get(2).eventType()).isEqualTo("EVIDENCE_OBSERVED");
        assertThat(timeline.get(2).timestamp()).isEqualTo(t1);

        assertThat(timeline.get(3).eventType()).isEqualTo("STATE_TRANSITION");
        assertThat(timeline.get(3).timestamp()).isEqualTo(t1);

        assertThat(timeline.get(4).eventType()).isEqualTo("STATE_TRANSITION");
        assertThat(timeline.get(4).timestamp()).isEqualTo(t2);

        // Derived snapshots verified
        assertThat(response.latestFusion().available()).isTrue();
        assertThat(response.latestFusion().decidedState()).isEqualTo("SUCCESS");
        assertThat(response.latestFusion().confidence()).isEqualTo(0.95);
        assertThat(response.latestFusion().scoresByState()).containsEntry("SUCCESS", 0.95);

        assertThat(response.latestDecision().available()).isTrue();
        assertThat(response.latestDecision().decision()).isEqualTo("VERIFY_SUCCESS");
        assertThat(response.latestDecision().confidence()).isEqualTo(0.95);
        assertThat(response.latestDecision().reason()).isEqualTo("High confidence commit");

        // Reservations summary verified
        assertThat(response.reservations()).hasSize(1);
        assertThat(response.reservations().get(0).resourceId()).isEqualTo("RES_A");
        assertThat(response.reservations().get(0).status()).isEqualTo("COMMITTED");
    }
}
