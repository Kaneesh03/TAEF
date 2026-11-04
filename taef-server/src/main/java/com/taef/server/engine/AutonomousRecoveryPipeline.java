package com.taef.server.engine;

import com.taef.core.engine.EvidenceCollector;
import com.taef.core.model.ReconciliationStatus;
import com.taef.core.model.RecoveryDecisionType;
import com.taef.core.model.RecoveryExecutionResult;
import com.taef.core.model.RecoveryExecutionStatus;
import com.taef.core.model.TransactionState;
import com.taef.server.evidence.ReliabilityLearningService;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import com.taef.server.recovery.ParticipantRecoveryDispatcher;
import com.taef.server.recovery.ParticipantRecoveryResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Orchestrates the end-to-end recovery pipeline for a single distributed transaction:
 * Evidence Collection &rarr; Fusion &amp; Decision &rarr; Decision Execution &rarr; Resource Reconciliation &rarr; Participant Dispatch &rarr; Adaptive Reliability Learning.
 *
 * <p><b>Database Boundaries:</b> This service is explicitly NOT annotated with {@code @Transactional}.
 * Keeping the orchestrator non-transactional ensures that no database connections or row locks are held
 * open during potentially slow or remote evidence collection calls. Each downstream stage manages its own
 * properly scoped transactions.
 */
@Service
public class AutonomousRecoveryPipeline {

    private static final Logger log = LoggerFactory.getLogger(AutonomousRecoveryPipeline.class);

    private final EvidenceCollector evidenceCollector;
    private final RecoveryExecutionService recoveryExecutionService;
    private final ResourceReconciliationService resourceReconciliationService;
    private final TransactionRepository transactionRepository;
    private final ParticipantRecoveryDispatcher participantRecoveryDispatcher;
    private final ReliabilityLearningService reliabilityLearningService;

    public AutonomousRecoveryPipeline(
            EvidenceCollector evidenceCollector,
            RecoveryExecutionService recoveryExecutionService,
            ResourceReconciliationService resourceReconciliationService,
            TransactionRepository transactionRepository) {
        this(evidenceCollector, recoveryExecutionService, resourceReconciliationService, transactionRepository, null, null);
    }

    public AutonomousRecoveryPipeline(
            EvidenceCollector evidenceCollector,
            RecoveryExecutionService recoveryExecutionService,
            ResourceReconciliationService resourceReconciliationService,
            TransactionRepository transactionRepository,
            ParticipantRecoveryDispatcher participantRecoveryDispatcher) {
        this(evidenceCollector, recoveryExecutionService, resourceReconciliationService, transactionRepository, participantRecoveryDispatcher, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AutonomousRecoveryPipeline(
            EvidenceCollector evidenceCollector,
            RecoveryExecutionService recoveryExecutionService,
            ResourceReconciliationService resourceReconciliationService,
            TransactionRepository transactionRepository,
            @org.springframework.beans.factory.annotation.Autowired(required = false) ParticipantRecoveryDispatcher participantRecoveryDispatcher,
            @org.springframework.beans.factory.annotation.Autowired(required = false) ReliabilityLearningService reliabilityLearningService) {
        this.evidenceCollector = Objects.requireNonNull(evidenceCollector, "evidenceCollector must not be null");
        this.recoveryExecutionService = Objects.requireNonNull(recoveryExecutionService, "recoveryExecutionService must not be null");
        this.resourceReconciliationService = Objects.requireNonNull(resourceReconciliationService, "resourceReconciliationService must not be null");
        this.transactionRepository = Objects.requireNonNull(transactionRepository, "transactionRepository must not be null");
        this.participantRecoveryDispatcher = participantRecoveryDispatcher;
        this.reliabilityLearningService = reliabilityLearningService;
    }

    /**
     * Protected no-arg constructor for test doubles and subclassing.
     */
    protected AutonomousRecoveryPipeline() {
        this.evidenceCollector = null;
        this.recoveryExecutionService = null;
        this.resourceReconciliationService = null;
        this.transactionRepository = null;
        this.participantRecoveryDispatcher = null;
        this.reliabilityLearningService = null;
    }

    /**
     * Executes the autonomous recovery pipeline for a given transaction.
     *
     * @param transactionId unique transaction identifier
     * @return summary result of the pipeline execution
     */
    public RecoveryPipelineResult processTransaction(String transactionId) {
        if (transactionId == null || transactionId.isBlank()) {
            return new RecoveryPipelineResult(
                    transactionId, null, null, null, null, null, false, "transactionId must not be null or blank"
            );
        }

        UUID uuid;
        try {
            uuid = UUID.fromString(transactionId);
        } catch (IllegalArgumentException e) {
            return new RecoveryPipelineResult(
                    transactionId, null, null, null, null, null, false, "Invalid UUID format: " + transactionId
            );
        }

        Optional<TransactionEntity> entityOpt = transactionRepository.findById(uuid);
        if (entityOpt.isEmpty()) {
            return new RecoveryPipelineResult(
                    transactionId, null, null, null, null, null, false, "Transaction not found: " + transactionId
            );
        }

        TransactionState stateBefore = entityOpt.get().getCurrentState();

        try {
            // Stage 1: Collect fresh evidence from all registered evidence sources
            log.info("Starting autonomous recovery for transaction {} from state {}", transactionId, stateBefore);
            evidenceCollector.collect(transactionId);

            // Stage 2: Evaluate fresh fusion decision and execute state transition
            RecoveryExecutionResult execResult = recoveryExecutionService.executeRecovery(transactionId);
            TransactionState postExecState = execResult.getStateAfter();
            RecoveryDecisionType decisionType = execResult.getDecision() != null ? execResult.getDecision().getDecision() : null;
            RecoveryExecutionStatus execStatus = execResult.getStatus();

            log.info("Recovery execution for transaction {} yielded status {}, transition: {} -> {}",
                    transactionId, execStatus, execResult.getStateBefore(), postExecState);

            // Stage 3: Resource reconciliation (conditionally executed on verified states)
            ReconciliationStatus reconciliationStatus = null;
            TransactionState finalState = postExecState;
            String message = execResult.getReason();

            if (postExecState == TransactionState.VERIFIED_SUCCESS || postExecState == TransactionState.VERIFIED_FAILURE) {
                ResourceReconciliationService.ReconciliationExecutionResult reconResult =
                        resourceReconciliationService.reconcile(transactionId);
                reconciliationStatus = reconResult.status();
                finalState = reconResult.stateAfter();
                message = execResult.getReason() + " | Reconciliation: " + reconResult.message();
                log.info("Resource reconciliation for transaction {} resulted in state {}", transactionId, finalState);

                // Stage 4: Remote participant recovery action dispatch
                if (participantRecoveryDispatcher != null && decisionType != null) {
                    try {
                        String appId = entityOpt.get().getAppId();
                        List<ParticipantRecoveryResult> dispatchResults =
                                participantRecoveryDispatcher.dispatchRecovery(appId, transactionId, decisionType);
                        log.info("Dispatched recovery actions to {} participant(s) for transaction {}",
                                dispatchResults.size(), transactionId);
                    } catch (Exception dispatchEx) {
                        log.error("Error during participant recovery dispatch for transaction {}: {}",
                                transactionId, dispatchEx.getMessage(), dispatchEx);
                    }
                }
            }

            // Stage 5: Adaptive Reliability Learning (after verified outcome in COMPLETED/COMPENSATED)
            if (reliabilityLearningService != null && (finalState == TransactionState.COMPLETED || finalState == TransactionState.COMPENSATED)) {
                try {
                    reliabilityLearningService.learnFromOutcome(uuid);
                    log.info("Adaptive reliability learning applied for transaction {}", transactionId);
                } catch (Exception learnEx) {
                    log.error("Error during reliability learning for transaction {}: {}",
                            transactionId, learnEx.getMessage(), learnEx);
                }
            }

            boolean success = (finalState == TransactionState.COMPLETED || finalState == TransactionState.COMPENSATED);
            double fusedConfidence = execResult.getDecision() != null ? execResult.getDecision().getConfidence() : 0.0;

            return new RecoveryPipelineResult(
                    transactionId,
                    stateBefore,
                    finalState,
                    decisionType,
                    execStatus,
                    reconciliationStatus,
                    success,
                    message,
                    fusedConfidence
            );

        } catch (Exception e) {
            log.error("Autonomous recovery pipeline encountered error for transaction {}: {}",
                    transactionId, e.getMessage(), e);

            TransactionState currentSafeState = transactionRepository.findById(uuid)
                    .map(TransactionEntity::getCurrentState)
                    .orElse(stateBefore);

            return new RecoveryPipelineResult(
                    transactionId,
                    stateBefore,
                    currentSafeState,
                    null,
                    null,
                    null,
                    false,
                    "Pipeline error: " + e.getMessage(),
                    0.0
            );
        }
    }

    /**
     * Immutable outcome record for autonomous recovery pipeline execution.
     */
    public record RecoveryPipelineResult(
            String transactionId,
            TransactionState stateBefore,
            TransactionState stateAfter,
            RecoveryDecisionType decisionType,
            RecoveryExecutionStatus executionStatus,
            ReconciliationStatus reconciliationStatus,
            boolean success,
            String message,
            double fusedConfidence
    ) {
        public RecoveryPipelineResult(
                String transactionId,
                TransactionState stateBefore,
                TransactionState stateAfter,
                RecoveryDecisionType decisionType,
                RecoveryExecutionStatus executionStatus,
                ReconciliationStatus reconciliationStatus,
                boolean success,
                String message) {
            this(transactionId, stateBefore, stateAfter, decisionType, executionStatus, reconciliationStatus, success, message, 0.0);
        }
    }
}
