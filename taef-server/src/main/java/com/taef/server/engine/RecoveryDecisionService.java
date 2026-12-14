package com.taef.server.engine;

import com.taef.core.engine.RecoveryDecisionEngine;
import com.taef.core.model.RecoveryDecision;
import com.taef.server.persistence.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * Service orchestrating the retrieval of transaction evidence fusion results
 * and evaluating the recovery decision via {@link RecoveryDecisionEngine}.
 *
 * <p>Strictly read-only: does not execute recovery actions and does not transition
 * the transaction's lifecycle state.
 */
@Service
public class RecoveryDecisionService {

    private final TransactionRepository transactionRepository;
    private final EvidenceFusionService evidenceFusionService;
    private final RecoveryDecisionEngine recoveryDecisionEngine;

    public RecoveryDecisionService(
            TransactionRepository transactionRepository,
            EvidenceFusionService evidenceFusionService,
            RecoveryDecisionEngine recoveryDecisionEngine) {
        this.transactionRepository = transactionRepository;
        this.evidenceFusionService = evidenceFusionService;
        this.recoveryDecisionEngine = recoveryDecisionEngine;
    }

    @Transactional(readOnly = true)
    public RecoveryExecutionResult evaluateRecoveryDecision(String transactionId) {
        UUID uuid = parseUuid(transactionId);

        if (!transactionRepository.existsById(uuid)) {
            throw new NoSuchElementException("transaction not found");
        }

        EvidenceFusionService.FusionExecutionResult fusionExecutionResult =
                evidenceFusionService.fuseTransactionEvidence(transactionId);

        RecoveryDecision decision = decideSnapshot(fusionExecutionResult);

        return new RecoveryExecutionResult(
                transactionId,
                decision,
                fusionExecutionResult.evidenceCount()
        );
    }

    public RecoveryDecision decideSnapshot(EvidenceFusionService.FusionExecutionResult snapshot) {
        RecoveryDecision proposed = recoveryDecisionEngine.decide(snapshot.fusionResult());
        return snapshot.checkout() == null ? proposed : snapshot.checkout().apply(proposed);
    }

    public record RecoveryExecutionResult(
            String transactionId,
            RecoveryDecision decision,
            int evidenceCount
    ) {}

    private UUID parseUuid(String transactionId) {
        try {
            return UUID.fromString(transactionId);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new NoSuchElementException("transaction not found");
        }
    }
}
