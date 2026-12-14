package com.taef.server.engine;

import com.taef.core.engine.FusionEngine;
import com.taef.core.engine.CheckoutAuthorityPolicy;
import com.taef.core.model.Evidence;
import com.taef.core.model.FusionResult;
import com.taef.server.persistence.EvidenceEntity;
import com.taef.server.persistence.EvidenceRepository;
import com.taef.server.persistence.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

@Service
public class EvidenceFusionService {

    private final EvidenceRepository evidenceRepository;
    private final TransactionRepository transactionRepository;
    private final FusionEngine fusionEngine;

    public EvidenceFusionService(
            EvidenceRepository evidenceRepository,
            TransactionRepository transactionRepository,
            FusionEngine fusionEngine) {
        this.evidenceRepository = evidenceRepository;
        this.transactionRepository = transactionRepository;
        this.fusionEngine = fusionEngine;
    }

    @Transactional(readOnly = true)
    public FusionExecutionResult fuseTransactionEvidence(String transactionId) {
        UUID uuid = parseUuid(transactionId);

        var tx = transactionRepository.findById(uuid)
                .orElseThrow(() -> new NoSuchElementException("transaction not found"));

        List<EvidenceEntity> entities = evidenceRepository.findByTransactionIdOrderByCapturedAtAsc(uuid);

        List<Evidence> evidenceList = entities.stream()
                .filter(e -> !tx.requiresCheckoutAuthority() || (tx.getEvidenceBatch() != null
                        && tx.getEvidenceBatch().equals(e.getEvidenceBatch())))
                .map(e -> new Evidence(
                        e.getSourceId(),
                        e.getTransactionId().toString(),
                        e.getReportedState(),
                        e.getCapturedAt(),
                        e.getReliabilityAtCapture()
                ))
                .toList();

        FusionResult fusionResult = fusionEngine.fuse(evidenceList);
        CheckoutAuthorityPolicy policy = tx.requiresCheckoutAuthority()
                ? new CheckoutAuthorityPolicy(observation(evidenceList, tx.getPaymentSource()),
                        observation(evidenceList, tx.getInventorySource()),
                        observation(evidenceList, tx.getOrderSource()))
                : null;
        return new FusionExecutionResult(transactionId, fusionResult, evidenceList.size(), policy);
    }

    private FusionResult observation(List<Evidence> evidence, String source) {
        return fusionEngine.fuse(evidence.stream().filter(e -> e.getSourceId().equals(source)).toList());
    }

    public record FusionExecutionResult(
            String transactionId,
            FusionResult fusionResult,
            int evidenceCount,
            CheckoutAuthorityPolicy checkout
    ) {}

    private UUID parseUuid(String transactionId) {
        try {
            return UUID.fromString(transactionId);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new NoSuchElementException("transaction not found");
        }
    }
}
