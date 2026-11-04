package com.taef.server.demo;

import com.taef.core.engine.ResourceManager;
import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.ReconciliationStatus;
import com.taef.core.model.RecoveryDecisionType;
import com.taef.core.model.RecoveryExecutionStatus;
import com.taef.core.model.TransactionState;
import com.taef.server.engine.AutonomousRecoveryPipeline;
import com.taef.server.engine.RecoveryWorker;
import com.taef.server.evidence.EvidenceSourceRegistry;
import com.taef.server.observability.RecoveryMetricsRegistry;
import com.taef.server.persistence.EvidenceSourceEntity;
import com.taef.server.persistence.EvidenceSourceRepository;
import com.taef.server.persistence.ResourceEntity;
import com.taef.server.persistence.ResourceRepository;
import com.taef.server.persistence.ResourceReservationRepository;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.when;

class DemonstrationServiceTest {

    private TransactionCoordinator transactionCoordinator;
    private ResourceManager resourceManager;
    private EvidenceSourceRegistry evidenceSourceRegistry;
    private AutonomousRecoveryPipeline autonomousRecoveryPipeline;
    private RecoveryWorker recoveryWorker;
    private RecoveryMetricsRegistry metricsRegistry;
    private TransactionRepository transactionRepository;
    private ResourceReservationRepository reservationRepository;
    private ResourceRepository resourceRepository;
    private EvidenceSourceRepository evidenceSourceRepository;

    private DemonstrationService service;

    @BeforeEach
    void setUp() {
        transactionCoordinator = Mockito.mock(TransactionCoordinator.class);
        resourceManager = Mockito.mock(ResourceManager.class);
        evidenceSourceRegistry = new EvidenceSourceRegistry();
        autonomousRecoveryPipeline = Mockito.mock(AutonomousRecoveryPipeline.class);
        recoveryWorker = Mockito.mock(RecoveryWorker.class);
        metricsRegistry = new RecoveryMetricsRegistry();
        transactionRepository = Mockito.mock(TransactionRepository.class);
        reservationRepository = Mockito.mock(ResourceReservationRepository.class);
        resourceRepository = Mockito.mock(ResourceRepository.class);
        evidenceSourceRepository = Mockito.mock(EvidenceSourceRepository.class);

        service = new DemonstrationService(
                transactionCoordinator,
                resourceManager,
                evidenceSourceRegistry,
                autonomousRecoveryPipeline,
                recoveryWorker,
                metricsRegistry,
                transactionRepository,
                reservationRepository,
                resourceRepository,
                evidenceSourceRepository
        );
    }

    @Test
    @DisplayName("Unknown scenario throws IllegalArgumentException")
    void unknownScenario_throwsIllegalArgumentException() {
        assertThatThrownBy(() -> service.runScenario("non-existent"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown scenario");
    }

    @Test
    @DisplayName("trust-learning scenario executes 3 rounds with decreasing flaky source and increasing honest sources")
    void trustLearningScenario_executesThreeRoundsSuccessfully() {
        UUID tx1 = UUID.randomUUID();
        UUID tx2 = UUID.randomUUID();
        UUID tx3 = UUID.randomUUID();

        when(transactionCoordinator.createTransaction(anyString(), anyList()))
                .thenReturn(tx1.toString(), tx2.toString(), tx3.toString());

        TransactionEntity entity1 = new TransactionEntity(tx1, "default_app", "DEMO-1", TransactionState.COMPENSATED, Instant.now(), Instant.now(), 0, null);
        TransactionEntity entity2 = new TransactionEntity(tx2, "default_app", "DEMO-2", TransactionState.COMPENSATED, Instant.now(), Instant.now(), 0, null);
        TransactionEntity entity3 = new TransactionEntity(tx3, "default_app", "DEMO-3", TransactionState.COMPENSATED, Instant.now(), Instant.now(), 0, null);

        when(transactionRepository.findById(tx1)).thenReturn(Optional.of(entity1));
        when(transactionRepository.findById(tx2)).thenReturn(Optional.of(entity2));
        when(transactionRepository.findById(tx3)).thenReturn(Optional.of(entity3));

        AutonomousRecoveryPipeline.RecoveryPipelineResult result1 = new AutonomousRecoveryPipeline.RecoveryPipelineResult(
                tx1.toString(), TransactionState.IN_DOUBT, TransactionState.COMPENSATED,
                RecoveryDecisionType.VERIFY_FAILURE, RecoveryExecutionStatus.APPLIED, ReconciliationStatus.RECONCILED, true, "Success", 0.864
        );
        AutonomousRecoveryPipeline.RecoveryPipelineResult result2 = new AutonomousRecoveryPipeline.RecoveryPipelineResult(
                tx2.toString(), TransactionState.IN_DOUBT, TransactionState.COMPENSATED,
                RecoveryDecisionType.VERIFY_FAILURE, RecoveryExecutionStatus.APPLIED, ReconciliationStatus.RECONCILED, true, "Success", 0.876
        );
        AutonomousRecoveryPipeline.RecoveryPipelineResult result3 = new AutonomousRecoveryPipeline.RecoveryPipelineResult(
                tx3.toString(), TransactionState.IN_DOUBT, TransactionState.COMPENSATED,
                RecoveryDecisionType.VERIFY_FAILURE, RecoveryExecutionStatus.APPLIED, ReconciliationStatus.RECONCILED, true, "Success", 0.888
        );

        when(autonomousRecoveryPipeline.processTransaction(tx1.toString())).thenReturn(result1);
        when(autonomousRecoveryPipeline.processTransaction(tx2.toString())).thenReturn(result2);
        when(autonomousRecoveryPipeline.processTransaction(tx3.toString())).thenReturn(result3);

        // Mock adapted reliability values returned after rounds
        when(evidenceSourceRepository.findById(argThat(id -> id != null && id.startsWith("source-a-"))))
                .thenReturn(
                        Optional.of(new EvidenceSourceEntity("source-a", 0.72, Instant.now())),
                        Optional.of(new EvidenceSourceEntity("source-a", 0.648, Instant.now())),
                        Optional.of(new EvidenceSourceEntity("source-a", 0.5832, Instant.now()))
                );

        when(evidenceSourceRepository.findById(argThat(id -> id != null && id.startsWith("source-h1-"))))
                .thenReturn(
                        Optional.of(new EvidenceSourceEntity("source-h1", 0.955, Instant.now())),
                        Optional.of(new EvidenceSourceEntity("source-h1", 0.9595, Instant.now())),
                        Optional.of(new EvidenceSourceEntity("source-h1", 0.96355, Instant.now()))
                );

        DemonstrationService.ScenarioExecutionResult executionResult = service.runScenario("trust-learning");

        assertThat(executionResult).isNotNull();
        assertThat(executionResult.scenarioName()).isEqualTo("trust-learning");
        assertThat(executionResult.success()).isTrue();
        assertThat(executionResult.rounds()).hasSize(3);

        DemonstrationService.TrustLearningRoundResult r1 = executionResult.rounds().get(0);
        assertThat(r1.finalState()).isEqualTo("COMPENSATED");
        assertThat(r1.reliabilityA()).isCloseTo(0.72, within(1e-4));
        assertThat(r1.reliabilityH1()).isCloseTo(0.955, within(1e-4));
        assertThat(r1.fusedConfidence()).isCloseTo(0.864, within(1e-4));

        DemonstrationService.TrustLearningRoundResult r2 = executionResult.rounds().get(1);
        assertThat(r2.reliabilityA()).isCloseTo(0.648, within(1e-4));
        assertThat(r2.reliabilityH1()).isCloseTo(0.9595, within(1e-4));

        DemonstrationService.TrustLearningRoundResult r3 = executionResult.rounds().get(2);
        assertThat(r3.reliabilityA()).isCloseTo(0.5832, within(1e-4));
        assertThat(r3.reliabilityH1()).isCloseTo(0.96355, within(1e-4));
    }
}
