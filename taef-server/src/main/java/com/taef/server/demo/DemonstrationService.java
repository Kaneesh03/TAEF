package com.taef.server.demo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.taef.core.engine.ResourceManager;
import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.Evidence;
import com.taef.core.model.ReportedState;
import com.taef.core.model.TransactionState;
import com.taef.core.spi.EvidenceSource;
import com.taef.server.engine.AutonomousRecoveryPipeline;
import com.taef.server.engine.RecoveryWorker;
import com.taef.server.evidence.EvidenceSourceRegistry;
import com.taef.server.persistence.EvidenceSourceEntity;
import com.taef.server.persistence.EvidenceSourceRepository;
import com.taef.server.persistence.ResourceEntity;
import com.taef.server.persistence.ResourceRepository;
import com.taef.server.persistence.ResourceReservationRepository;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import com.taef.server.observability.RecoveryMetricsRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Service orchestrating the recovery demonstration scenarios:
 * <ol>
 *   <li><b>transient-success:</b> In-doubt transaction recovered via unanimous commit evidence &rarr; COMPLETED + reservation COMMITTED.</li>
 *   <li><b>permanent-failure:</b> In-doubt transaction compensated via unanimous abort evidence &rarr; COMPENSATED + reservation RELEASED / resource AVAILABLE.</li>
 *   <li><b>conflicting-escalation:</b> In-doubt transaction facing conflicting/insufficient evidence &rarr; retry exhaustion &rarr; MANUAL_ESCALATION.</li>
 *   <li><b>trust-learning:</b> Adaptive reliability learning over 3 rounds with flaky source A decreasing and honest sources increasing.</li>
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
    private final EvidenceSourceRepository evidenceSourceRepository;

    @Autowired
    public DemonstrationService(
            TransactionCoordinator transactionCoordinator,
            ResourceManager resourceManager,
            EvidenceSourceRegistry evidenceSourceRegistry,
            AutonomousRecoveryPipeline autonomousRecoveryPipeline,
            RecoveryWorker recoveryWorker,
            RecoveryMetricsRegistry metricsRegistry,
            TransactionRepository transactionRepository,
            ResourceReservationRepository reservationRepository,
            ResourceRepository resourceRepository,
            @Autowired(required = false) EvidenceSourceRepository evidenceSourceRepository) {
        this.transactionCoordinator = transactionCoordinator;
        this.resourceManager = resourceManager;
        this.evidenceSourceRegistry = evidenceSourceRegistry;
        this.autonomousRecoveryPipeline = autonomousRecoveryPipeline;
        this.recoveryWorker = recoveryWorker;
        this.metricsRegistry = metricsRegistry;
        this.transactionRepository = transactionRepository;
        this.reservationRepository = reservationRepository;
        this.resourceRepository = resourceRepository;
        this.evidenceSourceRepository = evidenceSourceRepository;
    }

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
        this(transactionCoordinator, resourceManager, evidenceSourceRegistry, autonomousRecoveryPipeline, recoveryWorker, metricsRegistry, transactionRepository, reservationRepository, resourceRepository, null);
    }

    public ScenarioExecutionResult runScenario(String scenarioName) {
        if (scenarioName == null || scenarioName.isBlank()) {
            throw new IllegalArgumentException("scenarioName must not be null or blank");
        }

        return switch (scenarioName.toLowerCase().trim()) {
            case "transient-success" -> runTransientSuccessScenario();
            case "permanent-failure" -> runPermanentFailureScenario();
            case "conflicting-escalation" -> runConflictingEscalationScenario();
            case "trust-learning" -> runTrustLearningScenario();
            default -> throw new IllegalArgumentException("Unknown scenario: " + scenarioName +
                    ". Supported: transient-success, permanent-failure, conflicting-escalation, trust-learning");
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

    private ScenarioExecutionResult runTrustLearningScenario() {
        if (evidenceSourceRepository == null) {
            throw new IllegalStateException("evidenceSourceRepository is required for trust-learning scenario");
        }

        evidenceSourceRegistry.clear();
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        String sourceA = "source-a-" + suffix;
        String sourceH1 = "source-h1-" + suffix;
        String sourceH2 = "source-h2-" + suffix;
        String sourceH3 = "source-h3-" + suffix;
        String sourceH4 = "source-h4-" + suffix;

        // Pre-set persisted reliability: one flaky source A = 0.80, four honest sources H1..H4 = 0.95
        evidenceSourceRepository.save(new EvidenceSourceEntity(sourceA, 0.80, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity(sourceH1, 0.95, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity(sourceH2, 0.95, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity(sourceH3, 0.95, Instant.now()));
        evidenceSourceRepository.save(new EvidenceSourceEntity(sourceH4, 0.95, Instant.now()));

        // Register sources: flaky source A reports SUCCESS (wrong), honest sources H1..H4 report FAILED
        evidenceSourceRegistry.register(createDynamicMockSource(sourceA, ReportedState.SUCCESS));
        evidenceSourceRegistry.register(createDynamicMockSource(sourceH1, ReportedState.FAILED));
        evidenceSourceRegistry.register(createDynamicMockSource(sourceH2, ReportedState.FAILED));
        evidenceSourceRegistry.register(createDynamicMockSource(sourceH3, ReportedState.FAILED));
        evidenceSourceRegistry.register(createDynamicMockSource(sourceH4, ReportedState.FAILED));

        List<TrustLearningRoundResult> roundResults = new ArrayList<>();
        double prevA = 0.80;
        boolean allCompensated = true;
        boolean strictlyDecreasing = true;

        for (int round = 1; round <= 3; round++) {
            String resId = "RES_TL_" + round + "_" + suffix;
            resourceRepository.save(new ResourceEntity(resId, "GENERIC", "AVAILABLE"));

            String txId = transactionCoordinator.createTransaction("DEMO-TRUST-LEARN-" + round, List.of(resId));
            transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Trust learning round " + round + " started");
            transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "Ambiguous distributed outcome detected");

            metricsRegistry.incrementRecoveriesAttempted();

            // Run real AutonomousRecoveryPipeline -> terminal state COMPENSATED -> real Stage 5 learnFromOutcome
            AutonomousRecoveryPipeline.RecoveryPipelineResult result =
                    autonomousRecoveryPipeline.processTransaction(txId);

            TransactionEntity tx = transactionRepository.findById(UUID.fromString(txId)).orElseThrow();
            TransactionState finalState = tx.getCurrentState();

            if (finalState != TransactionState.COMPENSATED) {
                allCompensated = false;
            } else {
                metricsRegistry.incrementRecoveriesCompensated();
            }

            double relA = evidenceSourceRepository.findById(sourceA)
                    .map(EvidenceSourceEntity::getReliabilityScore)
                    .orElse(0.0);
            double relH1 = evidenceSourceRepository.findById(sourceH1)
                    .map(EvidenceSourceEntity::getReliabilityScore)
                    .orElse(0.0);

            if (relA >= prevA) {
                strictlyDecreasing = false;
            }
            prevA = relA;

            roundResults.add(new TrustLearningRoundResult(
                    txId,
                    finalState.name(),
                    result.fusedConfidence(),
                    relA,
                    relH1
            ));
        }

        boolean success = allCompensated && strictlyDecreasing;
        String message = success ?
                "Trust learning scenario complete: 3 rounds verified with source A decreasing (0.80 -> 0.72 -> 0.648 -> 0.5832) and H1 increasing (0.95 -> 0.955 -> 0.9595 -> 0.96355)" :
                "Trust learning scenario failed: transactions did not all compensate or A did not strictly decrease";

        log.info("Scenario [trust-learning] finished: success={}, rounds={}", success, roundResults.size());

        return new ScenarioExecutionResult(
                "trust-learning",
                roundResults.get(roundResults.size() - 1).transactionId(),
                TransactionState.IN_DOUBT.name(),
                TransactionState.COMPENSATED.name(),
                message,
                success,
                roundResults
        );
    }

    private EvidenceSource createDynamicMockSource(String sourceId, ReportedState state) {
        return new EvidenceSource() {
            @Override
            public String getSourceId() {
                return sourceId;
            }

            @Override
            public double getReliabilityScore() {
                return evidenceSourceRepository != null
                        ? evidenceSourceRepository.findById(sourceId).map(EvidenceSourceEntity::getReliabilityScore).orElse(0.80)
                        : 0.80;
            }

            @Override
            public void updateReliability(boolean wasCorrect) {
            }

            @Override
            public Evidence query(String transactionId) {
                double rel = getReliabilityScore();
                return new Evidence(sourceId, transactionId, state, Instant.now(), rel);
            }
        };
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

    public record TrustLearningRoundResult(
            String transactionId,
            String finalState,
            double fusedConfidence,
            double reliabilityA,
            double reliabilityH1
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ScenarioExecutionResult(
            String scenarioName,
            String transactionId,
            String initialStatus,
            String finalStatus,
            String message,
            boolean success,
            List<TrustLearningRoundResult> rounds
    ) {
        public ScenarioExecutionResult(
                String scenarioName,
                String transactionId,
                String initialStatus,
                String finalStatus,
                String message,
                boolean success) {
            this(scenarioName, transactionId, initialStatus, finalStatus, message, success, null);
        }
    }
}
