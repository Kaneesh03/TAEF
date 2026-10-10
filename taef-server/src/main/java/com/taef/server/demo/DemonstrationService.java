package com.taef.server.demo;

import com.taef.core.engine.ResourceManager;
import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.Evidence;
import com.taef.core.model.ReportedState;
import com.taef.core.model.TransactionState;
import com.taef.core.spi.EvidenceSource;
import com.taef.server.engine.AutonomousRecoveryPipeline;
import com.taef.server.engine.RecoveryWorker;
import com.taef.server.evidence.EvidenceSourceRegistry;
import com.taef.server.persistence.ResourceEntity;
import com.taef.server.persistence.ResourceRepository;
import com.taef.server.persistence.ResourceReservationRepository;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import com.taef.server.observability.RecoveryMetricsRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Service orchestrating the three canonical recovery demonstration scenarios:
 * <ol>
 *   <li><b>transient-success:</b> In-doubt transaction recovered via unanimous commit evidence &rarr; COMPLETED + reservation COMMITTED.</li>
 *   <li><b>permanent-failure:</b> In-doubt transaction compensated via unanimous abort evidence &rarr; COMPENSATED + reservation RELEASED / resource AVAILABLE.</li>
 *   <li><b>conflicting-escalation:</b> In-doubt transaction facing conflicting/insufficient evidence &rarr; retry exhaustion &rarr; MANUAL_ESCALATION.</li>
 * </ol>
 */
@Service
public class DemonstrationService {

    private static final Logger log = LoggerFactory.getLogger(DemonstrationService.class);

    private final TransactionCoordinator transactionCoordinator;
    private final ResourceManager resourceManager;
    private final EvidenceSourceRegistry evidenceSourceRegistry;
    private final AutonomousRecoveryPipeline autonomousRecoveryPipeline;
    private final RecoveryWorker recoveryWorker;
    private final RecoveryMetricsRegistry metricsRegistry;
    private final TransactionRepository transactionRepository;
    private final ResourceReservationRepository reservationRepository;
    private final ResourceRepository resourceRepository;

    public DemonstrationService(
            TransactionCoordinator transactionCoordinator,
            ResourceManager resourceManager,
            EvidenceSourceRegistry evidenceSourceRegistry,
            AutonomousRecoveryPipeline autonomousRecoveryPipeline,
            RecoveryWorker recoveryWorker,
            RecoveryMetricsRegistry metricsRegistry,
            TransactionRepository transactionRepository,
            ResourceReservationRepository reservationRepository,
            ResourceRepository resourceRepository) {
        this.transactionCoordinator = transactionCoordinator;
        this.resourceManager = resourceManager;
        this.evidenceSourceRegistry = evidenceSourceRegistry;
        this.autonomousRecoveryPipeline = autonomousRecoveryPipeline;
        this.recoveryWorker = recoveryWorker;
        this.metricsRegistry = metricsRegistry;
        this.transactionRepository = transactionRepository;
        this.reservationRepository = reservationRepository;
        this.resourceRepository = resourceRepository;
    }

    public ScenarioExecutionResult runScenario(String scenarioName) {
        if (scenarioName == null || scenarioName.isBlank()) {
            throw new IllegalArgumentException("scenarioName must not be null or blank");
        }

        return switch (scenarioName.toLowerCase().trim()) {
            case "transient-success" -> runTransientSuccessScenario();
            case "permanent-failure" -> runPermanentFailureScenario();
            case "conflicting-escalation" -> runConflictingEscalationScenario();
            default -> throw new IllegalArgumentException("Unknown scenario: " + scenarioName +
                    ". Supported: transient-success, permanent-failure, conflicting-escalation");
        };
    }

    private ScenarioExecutionResult runTransientSuccessScenario() {
        evidenceSourceRegistry.clear();
        String resId = "RES_SUCCESS_" + UUID.randomUUID().toString().substring(0, 8);
        resourceRepository.save(new ResourceEntity(resId, "GENERIC", "AVAILABLE"));

        String txId = transactionCoordinator.createTransaction("DEMO-ORDER-SUCCESS", List.of(resId));

        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Order processing started");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Network timeout during coordinator commit call");

        String sourceId = "sim-payment-success-" + UUID.randomUUID().toString().substring(0, 8);
        evidenceSourceRegistry.register(createStaticSource(sourceId, ReportedState.SUCCESS, 0.95));

        metricsRegistry.incrementRecoveriesAttempted();
        AutonomousRecoveryPipeline.RecoveryPipelineResult result =
                autonomousRecoveryPipeline.processTransaction(txId);

        TransactionEntity tx = transactionRepository.findById(UUID.fromString(txId)).orElseThrow();
        TransactionState finalState = tx.getCurrentState();

        boolean success = (finalState == TransactionState.COMPLETED);
        if (success) {
            metricsRegistry.incrementRecoveriesCompleted();
        }
        String message = success ?
                "Transient success recovery complete: transaction COMPLETED and resource reservation COMMITTED" :
                "Transient success recovery failed: final state was " + finalState;

        log.info("Scenario [transient-success] finished for tx {}: success={}, finalState={}", txId, success, finalState);

        return new ScenarioExecutionResult(
                "transient-success",
                txId,
                TransactionState.IN_DOUBT.name(),
                finalState.name(),
                message,
                success
        );
    }

    private ScenarioExecutionResult runPermanentFailureScenario() {
        evidenceSourceRegistry.clear();
        String resId = "RES_FAIL_" + UUID.randomUUID().toString().substring(0, 8);
        resourceRepository.save(new ResourceEntity(resId, "GENERIC", "AVAILABLE"));

        String txId = transactionCoordinator.createTransaction("DEMO-ORDER-FAIL", List.of(resId));

        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Payment processing initiated");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Communication partitioned during 2PC vote");

        String sourceId = "sim-payment-fail-" + UUID.randomUUID().toString().substring(0, 8);
        evidenceSourceRegistry.register(createStaticSource(sourceId, ReportedState.FAILED, 0.95));

        metricsRegistry.incrementRecoveriesAttempted();
        AutonomousRecoveryPipeline.RecoveryPipelineResult result =
                autonomousRecoveryPipeline.processTransaction(txId);

        TransactionEntity tx = transactionRepository.findById(UUID.fromString(txId)).orElseThrow();
        TransactionState finalState = tx.getCurrentState();

        boolean success = (finalState == TransactionState.COMPENSATED);
        if (success) {
            metricsRegistry.incrementRecoveriesCompensated();
        }
        String message = success ?
                "Permanent failure compensation complete: transaction COMPENSATED and resource reservation RELEASED" :
                "Permanent failure compensation failed: final state was " + finalState;

        log.info("Scenario [permanent-failure] finished for tx {}: success={}, finalState={}", txId, success, finalState);

        return new ScenarioExecutionResult(
                "permanent-failure",
                txId,
                TransactionState.IN_DOUBT.name(),
                finalState.name(),
                message,
                success
        );
    }

    private ScenarioExecutionResult runConflictingEscalationScenario() {
        evidenceSourceRegistry.clear();
        String resId = "RES_CONF_" + UUID.randomUUID().toString().substring(0, 8);
        resourceRepository.save(new ResourceEntity(resId, "GENERIC", "AVAILABLE"));

        String txId = transactionCoordinator.createTransaction("DEMO-ORDER-CONF", List.of(resId));

        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Distributed processing running");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Ambiguous partition with conflicting node reports");

        // Register conflicting evidence sources
        String srcA = "sim-node-a-" + UUID.randomUUID().toString().substring(0, 8);
        String srcB = "sim-node-b-" + UUID.randomUUID().toString().substring(0, 8);
        evidenceSourceRegistry.register(createStaticSource(srcA, ReportedState.SUCCESS, 0.50));
        evidenceSourceRegistry.register(createStaticSource(srcB, ReportedState.FAILED, 0.50));

        metricsRegistry.incrementRecoveriesAttempted();
        // Attempt recovery pipeline (will fail confidence threshold and yield WAIT or low confidence)
        autonomousRecoveryPipeline.processTransaction(txId);

        // Advance retry count to simulate backoff exhaustion and run recovery cycle housekeeping
        UUID uuid = UUID.fromString(txId);
        TransactionEntity tx = transactionRepository.findById(uuid).orElseThrow();
        if (tx.getCurrentState() == TransactionState.IN_DOUBT) {
            tx.setRetryCount(3);
            transactionRepository.save(tx);
            recoveryWorker.runRecoveryCycle();
        }

        TransactionEntity finalTx = transactionRepository.findById(uuid).orElseThrow();
        TransactionState finalState = finalTx.getCurrentState();

        boolean success = (finalState == TransactionState.MANUAL_ESCALATION);
        String message = success ?
                "Conflicting escalation complete: transaction transitioned to MANUAL_ESCALATION following retry budget exhaustion" :
                "Conflicting escalation failed: final state was " + finalState;

        log.info("Scenario [conflicting-escalation] finished for tx {}: success={}, finalState={}", txId, success, finalState);

        return new ScenarioExecutionResult(
                "conflicting-escalation",
                txId,
                TransactionState.IN_DOUBT.name(),
                finalState.name(),
                message,
                success
        );
    }

    private EvidenceSource createStaticSource(String sourceId, ReportedState state, double reliability) {
        return new EvidenceSource() {
            @Override
            public String getSourceId() {
                return sourceId;
            }

            @Override
            public double getReliabilityScore() {
                return reliability;
            }

            @Override
            public void updateReliability(boolean wasCorrect) {
            }

            @Override
            public Evidence query(String transactionId) {
                return new Evidence(sourceId, transactionId, state, Instant.now(), reliability);
            }
        };
    }

    public record ScenarioExecutionResult(
            String scenarioName,
            String transactionId,
            String initialStatus,
            String finalStatus,
            String message,
            boolean success
    ) {}
}
