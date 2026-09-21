package com.taef.server.engine;

import com.taef.core.engine.RecoveryOrchestrator;
import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.RecoveryDecision;
import com.taef.core.model.RecoveryExecutionResult;
import com.taef.server.persistence.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * Server-side orchestration service that coordinates the retrieval of fresh recovery
 * decisions and safely applies them via the {@link RecoveryOrchestrator} and {@link TransactionCoordinator}.
 *
 * <p>Enforces stale decision protection: never trusts a client-supplied decision, but always
 * re-evaluates the pipeline (Evidence &rarr; Fusion &rarr; Decision &rarr; Execution).
 */
@Service
public class RecoveryExecutionService {

    private final TransactionRepository transactionRepository;
    private final RecoveryDecisionService recoveryDecisionService;
    private final TransactionCoordinator transactionCoordinator;
    private final RecoveryOrchestrator recoveryOrchestrator;

    public RecoveryExecutionService(
            TransactionRepository transactionRepository,
            RecoveryDecisionService recoveryDecisionService,
            TransactionCoordinator transactionCoordinator,
            RecoveryOrchestrator recoveryOrchestrator) {
        this.transactionRepository = transactionRepository;
        this.recoveryDecisionService = recoveryDecisionService;
        this.transactionCoordinator = transactionCoordinator;
        this.recoveryOrchestrator = recoveryOrchestrator;
    }

    @Transactional
    public RecoveryExecutionResult executeRecovery(String transactionId) {
        UUID uuid = parseUuid(transactionId);

        if (!transactionRepository.existsById(uuid)) {
            throw new NoSuchElementException("transaction not found");
        }

        // Stale Decision Protection: always recompute decision from current evidence
        RecoveryDecisionService.RecoveryExecutionResult decisionResult =
                recoveryDecisionService.evaluateRecoveryDecision(transactionId);
        RecoveryDecision decision = decisionResult.decision();

        // Delegate to core framework-independent orchestrator
        return recoveryOrchestrator.execute(transactionId, decision, transactionCoordinator);
    }

    private UUID parseUuid(String transactionId) {
        try {
            return UUID.fromString(transactionId);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new NoSuchElementException("transaction not found");
        }
    }
}
