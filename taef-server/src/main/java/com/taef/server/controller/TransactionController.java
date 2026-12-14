package com.taef.server.controller;

import com.taef.core.engine.EvidenceCollector;
import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.Evidence;
import com.taef.core.model.FusionResult;
import com.taef.core.model.ReportedState;
import com.taef.core.model.TransactionState;
import com.taef.core.model.ReconciliationStatus;
import com.taef.core.model.RecoveryDecision;
import com.taef.core.model.RecoveryDecisionType;
import com.taef.core.model.RecoveryExecutionResult;
import com.taef.core.model.RecoveryExecutionStatus;
import com.taef.server.engine.EvidenceFusionService;
import com.taef.server.engine.RecoveryDecisionService;
import com.taef.server.engine.RecoveryExecutionService;
import com.taef.server.engine.ResourceReconciliationService;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionEventEntity;
import com.taef.server.persistence.TransactionEventRepository;
import com.taef.server.persistence.TransactionRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

@RestController
@RequestMapping("/transactions")
public class TransactionController {

    private final TransactionCoordinator transactionCoordinator;
    private final TransactionRepository transactionRepository;
    private final TransactionEventRepository transactionEventRepository;
    private final EvidenceCollector evidenceCollector;
    private final EvidenceFusionService evidenceFusionService;
    private final RecoveryDecisionService recoveryDecisionService;
    private final RecoveryExecutionService recoveryExecutionService;
    private final ResourceReconciliationService resourceReconciliationService;

    public TransactionController(TransactionCoordinator transactionCoordinator,
                                 TransactionRepository transactionRepository,
                                 TransactionEventRepository transactionEventRepository,
                                 EvidenceCollector evidenceCollector,
                                 EvidenceFusionService evidenceFusionService,
                                 RecoveryDecisionService recoveryDecisionService,
                                 RecoveryExecutionService recoveryExecutionService,
                                 ResourceReconciliationService resourceReconciliationService) {
        this.transactionCoordinator = transactionCoordinator;
        this.transactionRepository = transactionRepository;
        this.transactionEventRepository = transactionEventRepository;
        this.evidenceCollector = evidenceCollector;
        this.evidenceFusionService = evidenceFusionService;
        this.recoveryDecisionService = recoveryDecisionService;
        this.recoveryExecutionService = recoveryExecutionService;
        this.resourceReconciliationService = resourceReconciliationService;
    }

    @PostMapping
    public ResponseEntity<CreateTransactionResponse> createTransaction(@RequestBody CreateTransactionRequest request) {
        String transactionId = transactionCoordinator.createTransaction(request.orderId(), request.resourceIds());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new CreateTransactionResponse(transactionId, TransactionState.CREATED));
    }

    @PostMapping("/{id}/transition")
    public ResponseEntity<TransitionResponse> transition(@PathVariable("id") String id,
                                                         @RequestBody TransitionRequest request) {
        requireLegacyTransaction(id);
        transactionCoordinator.transitionTo(id, request.newState(), request.reason());
        return ResponseEntity.ok(new TransitionResponse(id, request.newState()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<TransactionDetailsResponse> getTransaction(@PathVariable("id") String id) {
        UUID uuid;
        try {
            uuid = UUID.fromString(id);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new NoSuchElementException("transaction not found");
        }

        TransactionEntity entity = transactionRepository.findById(uuid)
                .orElseThrow(() -> new NoSuchElementException("transaction not found"));

        List<TransactionEventEntity> events = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid);
        List<HistoryItemResponse> history = events.stream()
                .map(event -> new HistoryItemResponse(
                        event.getFromState(),
                        event.getToState(),
                        event.getReason(),
                        event.getOccurredAt()
                ))
                .toList();

        return ResponseEntity.ok(new TransactionDetailsResponse(
                entity.getTransactionId().toString(),
                entity.getCurrentState(),
                history
        ));
    }

    @PostMapping("/{id}/evidence/collect")
    public ResponseEntity<EvidenceCollectionResponse> collectEvidence(@PathVariable("id") String id) {
        requireLegacyTransaction(id);

        List<Evidence> collected = evidenceCollector.collect(id);
        List<EvidenceDto> dtos = collected.stream()
                .map(e -> new EvidenceDto(
                        e.getSourceId(),
                        e.getTransactionId(),
                        e.getReportedState(),
                        e.getTimestamp(),
                        e.getSourceReliabilityAtCapture()
                ))
                .toList();

        return ResponseEntity.ok(new EvidenceCollectionResponse(id, dtos));
    }

    private void requireLegacyTransaction(String id) {
        UUID uuid;
        try {
            uuid = UUID.fromString(id);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new NoSuchElementException("transaction not found");
        }

        var tx = transactionRepository.findById(uuid)
                .orElseThrow(() -> new NoSuchElementException("transaction not found"));
        if (tx.requiresCheckoutAuthority()) {
            throw new com.taef.server.engine.IllegalTransactionStateException(
                    "Use the authenticated recovery pipeline for checkout transactions.");
        }
    }

    @GetMapping("/{id}/evidence/fusion")
    public ResponseEntity<FusionResponse> getFusionResult(@PathVariable("id") String id) {
        EvidenceFusionService.FusionExecutionResult executionResult = evidenceFusionService.fuseTransactionEvidence(id);
        FusionResult result = executionResult.fusionResult();
        return ResponseEntity.ok(new FusionResponse(
                id,
                result.getDecidedState(),
                result.getConfidence(),
                result.getScoresByState(),
                executionResult.evidenceCount()
        ));
    }

    @GetMapping("/{id}/recovery/decision")
    public ResponseEntity<RecoveryDecisionResponse> getRecoveryDecision(@PathVariable("id") String id) {
        RecoveryDecisionService.RecoveryExecutionResult executionResult =
                recoveryDecisionService.evaluateRecoveryDecision(id);
        RecoveryDecision decision = executionResult.decision();
        return ResponseEntity.ok(new RecoveryDecisionResponse(
                id,
                decision.getDecision(),
                decision.getCandidateState(),
                decision.getConfidence(),
                decision.getAppliedThreshold(),
                decision.getReason(),
                decision.isRequiresMoreEvidence(),
                executionResult.evidenceCount()
        ));
    }

    @PostMapping("/{id}/recovery/execute")
    public ResponseEntity<RecoveryExecutionResponse> executeRecovery(@PathVariable("id") String id) {
        requireLegacyTransaction(id);
        RecoveryExecutionResult result = recoveryExecutionService.executeRecovery(id);
        return ResponseEntity.ok(new RecoveryExecutionResponse(
                result.getTransactionId(),
                result.getDecision().getDecision(),
                result.getStatus(),
                result.getStateBefore(),
                result.getStateAfter(),
                result.getReason(),
                result.isApplied(),
                result.isIdempotent()
        ));
    }

    @PostMapping("/{id}/reconcile")
    public ResponseEntity<ReconciliationResponse> reconcile(@PathVariable("id") String id) {
        requireLegacyTransaction(id);
        ResourceReconciliationService.ReconciliationExecutionResult result =
                resourceReconciliationService.reconcile(id);
        return ResponseEntity.ok(new ReconciliationResponse(
                result.transactionId(),
                result.stateBefore(),
                result.stateAfter(),
                result.status(),
                result.reservationsProcessed(),
                result.message()
        ));
    }

    public record CreateTransactionRequest(String orderId, List<String> resourceIds) {}

    public record CreateTransactionResponse(String transactionId, TransactionState state) {}

    public record TransitionRequest(TransactionState newState, String reason) {}

    public record TransitionResponse(String transactionId, TransactionState state) {}

    public record HistoryItemResponse(
            TransactionState fromState,
            TransactionState toState,
            String reason,
            Instant occurredAt
    ) {}

    public record TransactionDetailsResponse(
            String transactionId,
            TransactionState state,
            List<HistoryItemResponse> history
    ) {}

    public record EvidenceDto(
            String sourceId,
            String transactionId,
            ReportedState reportedState,
            Instant timestamp,
            double sourceReliabilityAtCapture
    ) {}

    public record EvidenceCollectionResponse(
            String transactionId,
            List<EvidenceDto> evidence
    ) {}

    public record FusionResponse(
            String transactionId,
            ReportedState decidedState,
            double confidence,
            Map<ReportedState, Double> scoresByState,
            int evidenceCount
    ) {}

    public record RecoveryDecisionResponse(
            String transactionId,
            RecoveryDecisionType decision,
            ReportedState state,
            double confidence,
            double threshold,
            String reason,
            boolean requiresMoreEvidence,
            int evidenceCount
    ) {}

    public record RecoveryExecutionResponse(
            String transactionId,
            RecoveryDecisionType decision,
            RecoveryExecutionStatus status,
            TransactionState stateBefore,
            TransactionState stateAfter,
            String reason,
            boolean applied,
            boolean idempotent
    ) {}

    public record ReconciliationResponse(
            String transactionId,
            TransactionState stateBefore,
            TransactionState stateAfter,
            ReconciliationStatus status,
            int reservationsProcessed,
            String message
    ) {}
}
