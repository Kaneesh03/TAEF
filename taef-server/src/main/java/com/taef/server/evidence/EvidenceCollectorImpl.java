package com.taef.server.evidence;

import com.taef.core.engine.EvidenceCollector;
import com.taef.core.model.Evidence;
import com.taef.core.spi.EvidenceSource;
import com.taef.server.persistence.EvidenceEntity;
import com.taef.server.persistence.EvidenceRepository;
import com.taef.server.persistence.EvidenceSourceEntity;
import com.taef.server.persistence.EvidenceSourceRepository;
import com.taef.server.persistence.TransactionRepository;
import com.taef.server.participant.TenantParticipantRegistry;
import com.taef.server.persistence.TransactionEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

@Service
public class EvidenceCollectorImpl implements EvidenceCollector {

    private static final Logger log = LoggerFactory.getLogger(EvidenceCollectorImpl.class);

    private final EvidenceSourceRegistry registry;
    private final EvidenceRepository evidenceRepository;
    private final EvidenceSourceRepository evidenceSourceRepository;
    private final TransactionRepository transactionRepository;
    private final TenantParticipantRegistry tenantParticipantRegistry;

    public EvidenceCollectorImpl(
            EvidenceSourceRegistry registry,
            EvidenceRepository evidenceRepository,
            EvidenceSourceRepository evidenceSourceRepository,
            TransactionRepository transactionRepository) {
        this(registry, evidenceRepository, evidenceSourceRepository, transactionRepository, null);
    }

    @Autowired
    public EvidenceCollectorImpl(
            EvidenceSourceRegistry registry,
            EvidenceRepository evidenceRepository,
            EvidenceSourceRepository evidenceSourceRepository,
            TransactionRepository transactionRepository,
            TenantParticipantRegistry tenantParticipantRegistry) {
        this.registry = registry;
        this.evidenceRepository = evidenceRepository;
        this.evidenceSourceRepository = evidenceSourceRepository;
        this.transactionRepository = transactionRepository;
        this.tenantParticipantRegistry = tenantParticipantRegistry;
    }

    @Override
    public void registerSource(EvidenceSource source) {
        registry.register(source);
        getOrInitPersistedReliability(source.getSourceId(), source.getReliabilityScore());
    }

    @Override
    @Transactional
    public List<Evidence> collect(String transactionId) {
        UUID uuid = parseUuid(transactionId);

        TransactionEntity tx = transactionRepository.findById(uuid)
                .orElseThrow(() -> new NoSuchElementException("transaction not found"));

        List<Evidence> collected = new ArrayList<>();
        Collection<EvidenceSource> sources = tenantParticipantRegistry != null
                ? tenantParticipantRegistry.getSourcesForApp(tx.getAppId())
                : registry.getAllSources();

        for (EvidenceSource source : sources) {
            try {
                // The database is the source of truth for evidence reliability at capture
                double persistedReliability = getOrInitPersistedReliability(
                        source.getSourceId(),
                        source.getReliabilityScore()
                );

                Evidence evidence = source.query(transactionId);
                if (evidence != null && source.getSourceId().equals(evidence.getSourceId())
                        && transactionId.equals(evidence.getTransactionId())) {
                    Evidence normalized = new Evidence(
                            evidence.getSourceId(),
                            evidence.getTransactionId(),
                            evidence.getReportedState(),
                            evidence.getTimestamp(),
                            persistedReliability
                    );
                    collected.add(normalized);
                } else {
                    log.warn("Evidence source '{}' returned absent or mismatched evidence for transaction '{}'",
                            source.getSourceId(), transactionId);
                }
            } catch (Exception ex) {
                // Critical TAEF distinction: A source communication failure does NOT crash
                // the collection process and does NOT become a business-level transaction failure.
                log.error("Failed to query evidence source '{}' for transaction '{}': {}",
                        source.getSourceId(), transactionId, ex.getMessage(), ex);
            }
        }

        // Advance even on an empty sweep. A failed query cannot reuse a prior confirmation.
        UUID batch = UUID.randomUUID();
        if (tx.requiresCheckoutAuthority()) tx.setEvidenceBatch(batch);
        for (Evidence evidence : collected) {
            EvidenceEntity entity = new EvidenceEntity(
                    uuid,
                    evidence.getSourceId(),
                    evidence.getReportedState(),
                    evidence.getSourceReliabilityAtCapture(),
                    evidence.getTimestamp()
            );
            entity.setEvidenceBatch(batch);
            evidenceRepository.save(entity);
        }

        return Collections.unmodifiableList(collected);
    }

    private double getOrInitPersistedReliability(String sourceId, double initialReliability) {
        return evidenceSourceRepository.findById(sourceId)
                .map(EvidenceSourceEntity::getReliabilityScore)
                .orElseGet(() -> {
                    EvidenceSourceEntity saved = evidenceSourceRepository.save(
                            new EvidenceSourceEntity(sourceId, initialReliability, Instant.now())
                    );
                    return saved.getReliabilityScore();
                });
    }

    private UUID parseUuid(String transactionId) {
        try {
            return UUID.fromString(transactionId);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new NoSuchElementException("transaction not found");
        }
    }
}
