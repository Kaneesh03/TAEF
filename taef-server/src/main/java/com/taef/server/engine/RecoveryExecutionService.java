package com.taef.server.engine;

import com.taef.core.engine.RecoveryOrchestrator;
import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.RecoveryDecision;
import com.taef.core.model.RecoveryExecutionResult;
import com.taef.server.persistence.TransactionRepository;
import com.taef.server.recovery.RecoveryDeliveryService;
import com.taef.core.model.RecoveryExecutionStatus;
import com.taef.core.model.TransactionState;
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
    private final RecoveryDeliveryService delivery;

    public RecoveryExecutionService(
            TransactionRepository transactionRepository,
            RecoveryDecisionService recoveryDecisionService,
            TransactionCoordinator transactionCoordinator,
            RecoveryOrchestrator recoveryOrchestrator, RecoveryDeliveryService delivery) {
        this.delivery = delivery;
        this.transactionRepository = transactionRepository;
        this.recoveryDecisionService = recoveryDecisionService;
        this.transactionCoordinator = transactionCoordinator;
        this.recoveryOrchestrator = recoveryOrchestrator;
    }

    @Transactional
    public RecoveryExecutionResult executeRecovery(String transactionId) {
        UUID uuid = parseUuid(transactionId);

        var tx = transactionRepository.lockForRecovery(uuid)
                .orElseThrow(() -> new NoSuchElementException("transaction not found"));

        // Stale Decision Protection: always recompute decision from current evidence
        RecoveryDecisionService.RecoveryExecutionResult decisionResult =
                recoveryDecisionService.evaluateRecoveryDecision(transactionId);
        RecoveryDecision decision = decisionResult.decision();

        // Delegate to core framework-independent orchestrator
        var result = recoveryOrchestrator.execute(transactionId, decision, transactionCoordinator);
        if (tx.requiresCheckoutAuthority() && result.getStatus() == RecoveryExecutionStatus.APPLIED
                && (result.getStateAfter() == TransactionState.VERIFIED_SUCCESS
                    || result.getStateAfter() == TransactionState.VERIFIED_FAILURE)) {
            delivery.prepare(tx, decision);
        }
        return result;
    }

    private UUID parseUuid(String transactionId) {
        try {
            return UUID.fromString(transactionId);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new NoSuchElementException("transaction not found");
        }
    }
}
