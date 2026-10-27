package com.taef.server.engine;

import com.taef.core.engine.EvidenceCollector;
import com.taef.core.model.*;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AutonomousRecoveryPipelineTest {

    private StubEvidenceCollector evidenceCollector;
    private StubRecoveryExecutionService recoveryExecutionService;
    private StubResourceReconciliationService resourceReconciliationService;
    private TransactionRepository transactionRepository;

    private AutonomousRecoveryPipeline pipeline;

    private final UUID txUuid = UUID.randomUUID();
    private final String txId = txUuid.toString();
    private TransactionEntity transactionEntity;

    @BeforeEach
    void setUp() {
        evidenceCollector = new StubEvidenceCollector();
        recoveryExecutionService = new StubRecoveryExecutionService();
        resourceReconciliationService = new StubResourceReconciliationService();

        transactionEntity = new TransactionEntity(
                txUuid,
                "order-123",
                TransactionState.IN_DOUBT,
                Instant.now(),
                Instant.now()
        );

        transactionRepository = (TransactionRepository) Proxy.newProxyInstance(
                TransactionRepository.class.getClassLoader(),
                new Class<?>[]{TransactionRepository.class},
                (proxy, method, args) -> {
                    if ("findById".equals(method.getName())) {
                        UUID id = (UUID) args[0];
                        return id.equals(txUuid) ? Optional.of(transactionEntity) : Optional.empty();
                    }
                    return null;
                }
        );

        pipeline = new AutonomousRecoveryPipeline(
                evidenceCollector,
                recoveryExecutionService,
                resourceReconciliationService,
                transactionRepository
        );
    }

    @Test
    @DisplayName("Success Flow: VERIFY_SUCCESS decision triggers reconciliation and transitions to COMPLETED")
    void processTransaction_successFlow_reconcilesToCompleted() {
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.VERIFY_SUCCESS, ReportedState.SUCCESS, 0.95, 0.80, "High confidence commit", false
        );
        recoveryExecutionService.nextResult = new RecoveryExecutionResult(
                txId, decision, RecoveryExecutionStatus.APPLIED, TransactionState.IN_DOUBT, TransactionState.VERIFIED_SUCCESS, "Transitioned to VERIFIED_SUCCESS"
        );

        resourceReconciliationService.nextResult = new ResourceReconciliationService.ReconciliationExecutionResult(
                txId, TransactionState.VERIFIED_SUCCESS, TransactionState.COMPLETED,
                ReconciliationStatus.RECONCILED, 2, "2 reservations committed"
        );

        AutonomousRecoveryPipeline.RecoveryPipelineResult result = pipeline.processTransaction(txId);

        assertThat(result.success()).isTrue();
        assertThat(result.stateBefore()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(result.stateAfter()).isEqualTo(TransactionState.COMPLETED);
        assertThat(result.decisionType()).isEqualTo(RecoveryDecisionType.VERIFY_SUCCESS);
        assertThat(result.executionStatus()).isEqualTo(RecoveryExecutionStatus.APPLIED);
        assertThat(result.reconciliationStatus()).isEqualTo(ReconciliationStatus.RECONCILED);

        assertThat(evidenceCollector.collectCount).isEqualTo(1);
        assertThat(recoveryExecutionService.executeCount).isEqualTo(1);
        assertThat(resourceReconciliationService.reconcileCount).isEqualTo(1);
    }

    @Test
    @DisplayName("Failure Flow: VERIFY_FAILURE decision triggers reconciliation and transitions to COMPENSATED")
    void processTransaction_failureFlow_reconcilesToCompensated() {
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.VERIFY_FAILURE, ReportedState.FAILED, 0.92, 0.80, "Confirmed abort", false
        );
        recoveryExecutionService.nextResult = new RecoveryExecutionResult(
                txId, decision, RecoveryExecutionStatus.APPLIED, TransactionState.IN_DOUBT, TransactionState.VERIFIED_FAILURE, "Transitioned to VERIFIED_FAILURE"
        );

        resourceReconciliationService.nextResult = new ResourceReconciliationService.ReconciliationExecutionResult(
                txId, TransactionState.VERIFIED_FAILURE, TransactionState.COMPENSATED,
                ReconciliationStatus.RECONCILED, 2, "2 reservations released"
        );

        AutonomousRecoveryPipeline.RecoveryPipelineResult result = pipeline.processTransaction(txId);

        assertThat(result.success()).isTrue();
        assertThat(result.stateBefore()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(result.stateAfter()).isEqualTo(TransactionState.COMPENSATED);
        assertThat(result.decisionType()).isEqualTo(RecoveryDecisionType.VERIFY_FAILURE);
        assertThat(result.reconciliationStatus()).isEqualTo(ReconciliationStatus.RECONCILED);

        assertThat(resourceReconciliationService.reconcileCount).isEqualTo(1);
    }

    @Test
    @DisplayName("Wait Decision: WAITING status does not invoke reconciliation and remains in IN_DOUBT")
    void processTransaction_waitDecision_doesNotReconcile() {
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.WAIT, null, 0.50, 0.80, "Evidence inconclusive", true
        );
        recoveryExecutionService.nextResult = new RecoveryExecutionResult(
                txId, decision, RecoveryExecutionStatus.WAITING, TransactionState.IN_DOUBT, TransactionState.IN_DOUBT, "Waiting for more evidence"
        );

        AutonomousRecoveryPipeline.RecoveryPipelineResult result = pipeline.processTransaction(txId);

        assertThat(result.success()).isFalse();
        assertThat(result.stateBefore()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(result.stateAfter()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(result.executionStatus()).isEqualTo(RecoveryExecutionStatus.WAITING);
        assertThat(result.reconciliationStatus()).isNull();

        assertThat(resourceReconciliationService.reconcileCount).isEqualTo(0);
    }

    @Test
    @DisplayName("Manual Escalation: MANUAL_ESCALATION does not invoke reconciliation")
    void processTransaction_manualEscalation_doesNotReconcile() {
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.MANUAL_ESCALATION, null, 0.40, 0.80, "Contradictory evidence", false
        );
        recoveryExecutionService.nextResult = new RecoveryExecutionResult(
                txId, decision, RecoveryExecutionStatus.APPLIED, TransactionState.IN_DOUBT, TransactionState.MANUAL_ESCALATION, "Escalated to manual intervention"
        );

        AutonomousRecoveryPipeline.RecoveryPipelineResult result = pipeline.processTransaction(txId);

        assertThat(result.success()).isFalse();
        assertThat(result.stateBefore()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(result.stateAfter()).isEqualTo(TransactionState.MANUAL_ESCALATION);
        assertThat(result.decisionType()).isEqualTo(RecoveryDecisionType.MANUAL_ESCALATION);
        assertThat(result.reconciliationStatus()).isNull();

        assertThat(resourceReconciliationService.reconcileCount).isEqualTo(0);
    }

    @Test
    @DisplayName("Error Isolation: Unexpected exception in collection returns failure result without corruption")
    void processTransaction_unexpectedException_returnsFailureResult() {
        evidenceCollector.throwException = true;

        AutonomousRecoveryPipeline.RecoveryPipelineResult result = pipeline.processTransaction(txId);

        assertThat(result.success()).isFalse();
        assertThat(result.stateBefore()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(result.stateAfter()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(result.message()).contains("Pipeline error: Simulated network timeout");

        assertThat(recoveryExecutionService.executeCount).isEqualTo(0);
        assertThat(resourceReconciliationService.reconcileCount).isEqualTo(0);
    }

    @Test
    @DisplayName("Validation: Non-existent transaction ID returns failure result immediately")
    void processTransaction_nonExistentTransaction_returnsFailureResult() {
        UUID missingUuid = UUID.randomUUID();

        AutonomousRecoveryPipeline.RecoveryPipelineResult result = pipeline.processTransaction(missingUuid.toString());

        assertThat(result.success()).isFalse();
        assertThat(result.message()).contains("Transaction not found");
        assertThat(evidenceCollector.collectCount).isEqualTo(0);
    }

    @Test
    @DisplayName("Participant Dispatch: Pipeline dispatches recovery actions when dispatcher is present")
    void processTransaction_withDispatcher_invokesRecoveryDispatch() {
        StubParticipantRecoveryDispatcher dispatcher = new StubParticipantRecoveryDispatcher();
        AutonomousRecoveryPipeline dispatchPipeline = new AutonomousRecoveryPipeline(
                evidenceCollector,
                recoveryExecutionService,
                resourceReconciliationService,
                transactionRepository,
                dispatcher
        );

        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.VERIFY_SUCCESS, ReportedState.SUCCESS, 0.95, 0.80, "High confidence commit", false
        );
        recoveryExecutionService.nextResult = new RecoveryExecutionResult(
                txId, decision, RecoveryExecutionStatus.APPLIED, TransactionState.IN_DOUBT, TransactionState.VERIFIED_SUCCESS, "Transitioned to VERIFIED_SUCCESS"
        );

        resourceReconciliationService.nextResult = new ResourceReconciliationService.ReconciliationExecutionResult(
                txId, TransactionState.VERIFIED_SUCCESS, TransactionState.COMPLETED,
                ReconciliationStatus.RECONCILED, 2, "2 reservations committed"
        );

        AutonomousRecoveryPipeline.RecoveryPipelineResult result = dispatchPipeline.processTransaction(txId);

        assertThat(result.success()).isTrue();
        assertThat(dispatcher.dispatchCount).isEqualTo(1);
        assertThat(dispatcher.lastTxId).isEqualTo(txId);
        assertThat(dispatcher.lastDecision).isEqualTo(RecoveryDecisionType.VERIFY_SUCCESS);
    }

    // --- Lightweight test doubles (ByteBuddy / Mockito immune) ---

    static class StubParticipantRecoveryDispatcher extends com.taef.server.recovery.ParticipantRecoveryDispatcher {
        int dispatchCount = 0;
        String lastAppId;
        String lastTxId;
        RecoveryDecisionType lastDecision;

        StubParticipantRecoveryDispatcher() {
            super(org.mockito.Mockito.mock(com.taef.server.participant.ParticipantConfigRepository.class));
        }

        @Override
        public List<com.taef.server.recovery.ParticipantRecoveryResult> dispatchRecovery(
                String appId, String transactionId, RecoveryDecisionType decision) {
            dispatchCount++;
            lastAppId = appId;
            lastTxId = transactionId;
            lastDecision = decision;
            return List.of(com.taef.server.recovery.ParticipantRecoveryResult.success(
                    "part-1", com.taef.server.recovery.ParticipantRecoveryAction.CONFIRM, "key-1", 200, "OK"
            ));
        }
    }

    static class StubEvidenceCollector implements EvidenceCollector {
        boolean throwException = false;
        int collectCount = 0;
        String lastTxId;

        @Override
        public void registerSource(com.taef.core.spi.EvidenceSource source) {
            // no-op for stub
        }

        @Override
        public List<Evidence> collect(String transactionId) {
            collectCount++;
            lastTxId = transactionId;
            if (throwException) {
                throw new RuntimeException("Simulated network timeout");
            }
            return Collections.emptyList();
        }
    }

    static class StubRecoveryExecutionService extends RecoveryExecutionService {
        RecoveryExecutionResult nextResult;
        int executeCount = 0;
        String lastTxId;

        StubRecoveryExecutionService() {
            super(null, null, null, null);
        }

        @Override
        public RecoveryExecutionResult executeRecovery(String transactionId) {
            executeCount++;
            lastTxId = transactionId;
            return nextResult;
        }
    }

    static class StubResourceReconciliationService extends ResourceReconciliationService {
        ReconciliationExecutionResult nextResult;
        int reconcileCount = 0;
        String lastTxId;

        StubResourceReconciliationService() {
            super(null, null, null, null);
        }

        @Override
        public ReconciliationExecutionResult reconcile(String transactionId) {
            reconcileCount++;
            lastTxId = transactionId;
            return nextResult;
        }
    }
}
