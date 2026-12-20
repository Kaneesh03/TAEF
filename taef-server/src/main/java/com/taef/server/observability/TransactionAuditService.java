package com.taef.server.observability;

import com.taef.core.model.FusionResult;
import com.taef.core.model.RecoveryDecision;
import com.taef.core.model.ReportedState;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * Service consolidating persisted transaction state, event history, evidence observations,
 * and resource reservations into a chronologically unified audit timeline.
 *
 * <p>Enforces zero schema modifications by evaluating derived fusion and decision snapshots
 * on-the-fly from immutable persisted evidence observations.
 */
@Service
public class TransactionAuditService {

    private final TransactionRepository transactionRepository;
    private final TransactionEventRepository transactionEventRepository;
    private final EvidenceRepository evidenceRepository;
    private final ResourceReservationRepository reservationRepository;
    private final EvidenceFusionService evidenceFusionService;
    private final RecoveryDecisionService recoveryDecisionService;

    public TransactionAuditService(
            TransactionRepository transactionRepository,
            TransactionEventRepository transactionEventRepository,
            EvidenceRepository evidenceRepository,
            ResourceReservationRepository reservationRepository,
            EvidenceFusionService evidenceFusionService,
            RecoveryDecisionService recoveryDecisionService) {
        this.transactionRepository = transactionRepository;
        this.transactionEventRepository = transactionEventRepository;
        this.evidenceRepository = evidenceRepository;
        this.reservationRepository = reservationRepository;
        this.evidenceFusionService = evidenceFusionService;
        this.recoveryDecisionService = recoveryDecisionService;
    }

    @Transactional(readOnly = true)
    public TransactionAuditResponse buildAuditTimeline(String transactionId) {
        String tenantId = com.taef.server.security.TenantContext.isPresent()
                ? com.taef.server.security.TenantContext.getCurrentTenant()
                : null;
        return buildAuditTimeline(transactionId, tenantId);
    }

    @org.springframework.beans.factory.annotation.Value("${taef.fusion.lambda:0.01}")
    private double decayRate = 0.01;

    @Transactional(readOnly = true)
    public TransactionAuditResponse buildAuditTimeline(String transactionId, String expectedAppId) {
        UUID uuid = parseUuid(transactionId);

        TransactionEntity tx = transactionRepository.findById(uuid)
                .orElseThrow(() -> new NoSuchElementException("transaction not found"));

        if (expectedAppId != null && !expectedAppId.isBlank()) {
            if (!expectedAppId.equals(tx.getAppId())) {
                throw new NoSuchElementException("transaction not found");
            }
        }

        TransactionSummary txSummary = new TransactionSummary(
                tx.getTransactionId().toString(),
                tx.getOrderId(),
                tx.getCurrentState().name(),
                tx.getRetryCount(),
                tx.getNextRetryAt(),
                tx.getCreatedAt(),
                tx.getUpdatedAt()
        );

        List<TimelineEntry> timeline = new ArrayList<>();

        // 1. Transaction Creation Event
        timeline.add(new TimelineEntry(
                tx.getCreatedAt(),
                "TRANSACTION_CREATED",
                "RECORDED_FACT",
                "Transaction created with initial status CREATED",
                Map.of("orderId", tx.getOrderId() != null ? tx.getOrderId() : "")
        ));

        // 2. Resource Reservations
        List<ResourceReservationEntity> reservations = reservationRepository.findByTransactionIdOrderByReservedAtAsc(uuid);
        List<ReservationSummary> reservationSummaries = new ArrayList<>();
        for (ResourceReservationEntity res : reservations) {
            reservationSummaries.add(new ReservationSummary(
                    res.getResourceId(),
                    res.getStatus(),
                    res.getReservedAt(),
                    res.getExpiresAt()
            ));

            Map<String, Object> details = new HashMap<>();
            details.put("resourceId", res.getResourceId());
            details.put("status", res.getStatus());
            if (res.getExpiresAt() != null) {
                details.put("expiresAt", res.getExpiresAt().toString());
            }

            timeline.add(new TimelineEntry(
                    res.getReservedAt(),
                    "RESOURCE_RESERVED",
                    "RECORDED_FACT",
                    "Resource reserved: " + res.getResourceId() + " (status=" + res.getStatus() + ")",
                    details
            ));
        }

        // 3. Evidence Observations
        List<EvidenceEntity> evidenceList = evidenceRepository.findByTransactionIdOrderByCapturedAtAsc(uuid);
        Instant observedAt = Instant.now();
        for (EvidenceEntity ev : evidenceList) {
            Map<String, Object> details = new HashMap<>();
            details.put("sourceId", ev.getSourceId());
            details.put("reportedState", ev.getReportedState().name());
            details.put("reliabilityAtCapture", ev.getReliabilityAtCapture());
            details.put("inCurrentBatch", !tx.requiresCheckoutAuthority() ||
                    (tx.getEvidenceBatch() != null && tx.getEvidenceBatch().equals(ev.getEvidenceBatch())));
            details.put("decayRate", decayRate);
            details.put("asOf", observedAt.toString());

            timeline.add(new TimelineEntry(
                    ev.getCapturedAt(),
                    "EVIDENCE_OBSERVED",
                    "RECORDED_FACT",
                    "Evidence observed from source " + ev.getSourceId() + ": " + ev.getReportedState(),
                    details
            ));
        }

        // 4. State Transitions
        List<TransactionEventEntity> events = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid);
        for (TransactionEventEntity ev : events) {
            Map<String, Object> details = new HashMap<>();
            details.put("fromState", ev.getFromState() != null ? ev.getFromState().name() : null);
            details.put("toState", ev.getToState().name());
            details.put("reason", ev.getReason() != null ? ev.getReason() : "");

            timeline.add(new TimelineEntry(
                    ev.getOccurredAt(),
                    "STATE_TRANSITION",
                    "RECORDED_FACT",
                    "Transitioned from " + (ev.getFromState() != null ? ev.getFromState() : "INITIAL") + " to " + ev.getToState() +
                            (ev.getReason() != null && !ev.getReason().isBlank() ? " (" + ev.getReason() + ")" : ""),
                    details
            ));
        }

        // 5. Deterministic Timeline Ordering with Tie-Breaker
        timeline.sort(Comparator
                .comparing(TimelineEntry::timestamp)
                .thenComparingInt(entry -> priorityOf(entry.eventType()))
                .thenComparing(TimelineEntry::description));

        // 6. Latest Derived Fusion and Decision Snapshots
        DerivedFusionSnapshot derivedFusion;
        DerivedDecisionSnapshot derivedDecision;

        if (evidenceList.isEmpty()) {
            derivedFusion = new DerivedFusionSnapshot(
                    false,
                    null,
                    null,
                    Map.of(),
                    0,
                    "No evidence observations recorded for transaction"
            );
            derivedDecision = new DerivedDecisionSnapshot(
                    false,
                    null,
                    null,
                    null,
                    null,
                    null,
                    "No recovery decision available: no evidence recorded"
            );
        } else {
            EvidenceFusionService.FusionExecutionResult fusionExec = evidenceFusionService.fuseTransactionEvidence(transactionId);
            FusionResult fusionResult = fusionExec.fusionResult();

            Map<String, Double> scoreMap = new LinkedHashMap<>();
            if (fusionResult.getScoresByState() != null) {
                for (Map.Entry<ReportedState, Double> entry : fusionResult.getScoresByState().entrySet()) {
                    scoreMap.put(entry.getKey().name(), entry.getValue());
                }
            }

            derivedFusion = new DerivedFusionSnapshot(
                    true,
                    fusionResult.getDecidedState() != null ? fusionResult.getDecidedState().name() : null,
                    fusionResult.getConfidence(),
                    scoreMap,
                    fusionExec.evidenceCount(),
                    "Derived on-the-fly from persisted evidence observations"
            );

            // Reusing the snapshot prevents decay between the displayed score and decision.
            RecoveryDecision decision = recoveryDecisionService.decideSnapshot(fusionExec);

            derivedDecision = new DerivedDecisionSnapshot(
                    true,
                    decision.getDecision().name(),
                    decision.getConfidence(),
                    decision.getAppliedThreshold(),
                    decision.getReason(),
                    decision.isRequiresMoreEvidence(),
                    "Derived on-the-fly from latest fusion result"
            );
        }

        return new TransactionAuditResponse(
                txSummary,
                timeline,
                derivedFusion,
                derivedDecision,
                reservationSummaries,
                tx.requiresCheckoutAuthority() ? transactionRepository.deliveryStatus(uuid) : List.of()
        );
    }

    private int priorityOf(String eventType) {
        return switch (eventType) {
            case "TRANSACTION_CREATED" -> 0;
            case "RESOURCE_RESERVED" -> 1;
            case "EVIDENCE_OBSERVED" -> 2;
            case "STATE_TRANSITION" -> 3;
            default -> 4;
        };
    }

    private UUID parseUuid(String transactionId) {
        try {
            return UUID.fromString(transactionId);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new NoSuchElementException("transaction not found");
        }
    }

    public record TransactionAuditResponse(
            TransactionSummary transaction,
            List<TimelineEntry> timeline,
            DerivedFusionSnapshot latestFusion,
            DerivedDecisionSnapshot latestDecision,
            List<ReservationSummary> reservations,
            List<TransactionRepository.DeliveryStatus> recoveryActions
    ) {}

    public record TransactionSummary(
            String transactionId,
            String orderId,
            String status,
            int retryCount,
            Instant nextRetryAt,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record TimelineEntry(
            Instant timestamp,
            String eventType,
            String category,
            String description,
            Map<String, Object> details
    ) {}

    public record DerivedFusionSnapshot(
            boolean available,
            String decidedState,
            Double confidence,
            Map<String, Double> scoresByState,
            int evidenceCount,
            String message
    ) {}

    public record DerivedDecisionSnapshot(
            boolean available,
            String decision,
            Double confidence,
            Double appliedThreshold,
            String reason,
            Boolean requiresMoreEvidence,
            String message
    ) {}

    public record ReservationSummary(
            String resourceId,
            String status,
            Instant reservedAt,
            Instant expiresAt
    ) {}
}
