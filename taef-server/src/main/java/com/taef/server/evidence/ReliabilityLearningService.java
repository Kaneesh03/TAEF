package com.taef.server.evidence;

import com.taef.core.learning.ReliabilityConfig;
import com.taef.core.learning.ReliabilityUpdater;
import com.taef.core.model.ReportedState;
import com.taef.core.model.TransactionState;
import com.taef.server.persistence.EvidenceEntity;
import com.taef.server.persistence.EvidenceRepository;
import com.taef.server.persistence.EvidenceSourceEntity;
import com.taef.server.persistence.EvidenceSourceRepository;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Service that closes the adaptive reliability learning loop.
 *
 * <p>When a transaction achieves a verified terminal outcome (COMPLETED &rarr; true outcome was SUCCESS;
 * COMPENSATED &rarr; true outcome was FAILED), this service compares the empirical outcome against the
 * reported observations of each evidence source, computes the updated reliability using an Exponential
 * Moving Average (EMA) via {@link ReliabilityUpdater}, and atomically persists the updated scores into
 * PostgreSQL.
 *
 * <p>Guarantees:
 * <ul>
 *   <li><b>Verified Ground Truth:</b> Learns only after resource reconciliation has succeeded and committed the
 *       terminal state, preventing runaway confirmation bias from unexecuted decisions.</li>
 *   <li><b>At-Most-Once Execution:</b> Guarded by {@code reliability_learned = true} in the same transaction.</li>
 *   <li><b>Latest Observation:</b> Evaluates the latest evidence row per source for the transaction.</li>
 *   <li><b>Uncertainty Preservation:</b> {@code UNKNOWN} reports are skipped without penalizing or inflating trust.</li>
 * </ul>
 */
@Service
public class ReliabilityLearningService {

    private static final Logger log = LoggerFactory.getLogger(ReliabilityLearningService.class);

    private final TransactionRepository transactionRepository;
    private final EvidenceRepository evidenceRepository;
    private final EvidenceSourceRepository evidenceSourceRepository;
    private final ReliabilityConfig reliabilityConfig;

    @Autowired
    public ReliabilityLearningService(
            TransactionRepository transactionRepository,
            EvidenceRepository evidenceRepository,
            EvidenceSourceRepository evidenceSourceRepository,
            @Value("${taef.reliability.alpha:0.1}") double alpha,
            @Value("${taef.reliability.min:0.05}") double min,
            @Value("${taef.reliability.max:0.99}") double max) {
        this(transactionRepository, evidenceRepository, evidenceSourceRepository, new ReliabilityConfig(alpha, min, max));
    }

    public ReliabilityLearningService(
            TransactionRepository transactionRepository,
            EvidenceRepository evidenceRepository,
            EvidenceSourceRepository evidenceSourceRepository,
            ReliabilityConfig reliabilityConfig) {
        this.transactionRepository = Objects.requireNonNull(transactionRepository, "transactionRepository must not be null");
        this.evidenceRepository = Objects.requireNonNull(evidenceRepository, "evidenceRepository must not be null");
        this.evidenceSourceRepository = Objects.requireNonNull(evidenceSourceRepository, "evidenceSourceRepository must not be null");
        this.reliabilityConfig = reliabilityConfig != null ? reliabilityConfig : ReliabilityConfig.defaultConfig();
    }

    public ReliabilityLearningService(
            TransactionRepository transactionRepository,
            EvidenceRepository evidenceRepository,
            EvidenceSourceRepository evidenceSourceRepository) {
        this(transactionRepository, evidenceRepository, evidenceSourceRepository, ReliabilityConfig.defaultConfig());
    }

    @Transactional
    public void learnFromOutcome(UUID transactionId) {
        if (transactionId == null) {
            return;
        }

        Optional<TransactionEntity> txOpt = transactionRepository.findById(transactionId);
        if (txOpt.isEmpty()) {
            log.warn("Cannot learn reliability: transaction {} not found", transactionId);
            return;
        }

        TransactionEntity tx = txOpt.get();

        // 1. Guard: Run only if reliability has not yet been learned
        if (tx.isReliabilityLearned()) {
            log.debug("Skipping reliability learning for transaction {}: already learned", transactionId);
            return;
        }

        // 2. Guard: Must be in terminal verified state (COMPLETED or COMPENSATED)
        TransactionState state = tx.getCurrentState();
        ReportedState truth;
        if (state == TransactionState.COMPLETED) {
            truth = ReportedState.SUCCESS;
        } else if (state == TransactionState.COMPENSATED) {
            truth = ReportedState.FAILED;
        } else {
            log.debug("Skipping reliability learning for transaction {}: state {} is non-terminal / unverified",
                    transactionId, state);
            return;
        }

        // 3. For each source, take its LATEST evidence row for this transaction
        List<EvidenceEntity> evidenceList = evidenceRepository.findByTransactionIdOrderByCapturedAtAsc(transactionId);
        if (evidenceList.isEmpty()) {
            log.debug("No evidence rows found for transaction {}", transactionId);
            tx.setReliabilityLearned(true);
            tx.setUpdatedAt(Instant.now());
            transactionRepository.save(tx);
            return;
        }

        Map<String, EvidenceEntity> latestBySource = new LinkedHashMap<>();
        for (EvidenceEntity ev : evidenceList) {
            latestBySource.put(ev.getSourceId(), ev);
        }

        // 4. Update reliability for each source with valid report
        for (Map.Entry<String, EvidenceEntity> entry : latestBySource.entrySet()) {
            String sourceId = entry.getKey();
            EvidenceEntity latestEvidence = entry.getValue();
            ReportedState reported = latestEvidence.getReportedState();

            // UNKNOWN reports are skipped (no update)
            if (reported == null || reported == ReportedState.UNKNOWN) {
                log.debug("Skipping source '{}' for tx {}: reported state was {}", sourceId, transactionId, reported);
                continue;
            }

            boolean wasCorrect = (reported == truth);

            EvidenceSourceEntity sourceEntity = evidenceSourceRepository.findById(sourceId)
                    .orElseGet(() -> new EvidenceSourceEntity(sourceId, latestEvidence.getReliabilityAtCapture(), Instant.now()));

            double currentScore = sourceEntity.getReliabilityScore();
            double updatedScore = ReliabilityUpdater.update(currentScore, wasCorrect, reliabilityConfig);

            sourceEntity.setReliabilityScore(updatedScore);
            sourceEntity.setLastUpdated(Instant.now());
            evidenceSourceRepository.save(sourceEntity);

            log.info("Adapted reliability for source '{}' on tx {}: {} -> {} (reported={}, truth={}, correct={})",
                    sourceId, transactionId, currentScore, updatedScore, reported, truth, wasCorrect);
        }

        // 5. Mark reliability learned to prevent double-counting
        tx.setReliabilityLearned(true);
        tx.setUpdatedAt(Instant.now());
        transactionRepository.save(tx);
    }

    public ReliabilityConfig getReliabilityConfig() {
        return reliabilityConfig;
    }
}
