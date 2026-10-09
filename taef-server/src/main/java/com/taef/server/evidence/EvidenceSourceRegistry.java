package com.taef.server.evidence;

import com.taef.core.spi.EvidenceSource;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-side registry responsible for maintaining the registered {@link EvidenceSource} instances.
 * Automatically discovers Spring-managed EvidenceSource beans via constructor injection,
 * and also allows programmatic registration.
 */
@Component
public class EvidenceSourceRegistry {

    private final Map<String, EvidenceSource> sources = new ConcurrentHashMap<>();

    public EvidenceSourceRegistry() {
    }

    @org.springframework.beans.factory.annotation.Autowired
    public EvidenceSourceRegistry(List<EvidenceSource> initialSources) {
        if (initialSources != null) {
            for (EvidenceSource source : initialSources) {
                register(source);
            }
        }
    }

    /**
     * Registers an {@link EvidenceSource}. Rejects duplicate source IDs.
     *
     * @param source the evidence source to register
     * @throws IllegalArgumentException if source is null, has null sourceId, or sourceId is already registered
     */
    public void register(EvidenceSource source) {
        if (source == null || source.getSourceId() == null || source.getSourceId().isBlank()) {
            throw new IllegalArgumentException("EvidenceSource and sourceId must not be null or blank");
        }
        EvidenceSource existing = sources.putIfAbsent(source.getSourceId(), source);
        if (existing != null) {
            throw new IllegalArgumentException("Duplicate source ID: " + source.getSourceId());
        }
    }

    /**
     * Looks up an {@link EvidenceSource} by its source ID.
     */
    public Optional<EvidenceSource> findBySourceId(String sourceId) {
        if (sourceId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(sources.get(sourceId));
    }

    /**
     * Returns a safe, unmodifiable view of all registered {@link EvidenceSource} instances.
     */
    public Collection<EvidenceSource> getAllSources() {
        return Collections.unmodifiableCollection(sources.values());
    }

    /**
     * Returns the count of registered sources.
     */
    public int size() {
        return sources.size();
    }

    /**
     * Clears all registered sources.
     */
    public void clear() {
        sources.clear();
    }
}
