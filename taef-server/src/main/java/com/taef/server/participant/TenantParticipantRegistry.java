package com.taef.server.participant;

import com.taef.core.spi.EvidenceSource;
import com.taef.server.evidence.EvidenceSourceRegistry;
import com.taef.server.evidence.source.DynamicParticipantEvidenceSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * Resolves {@link EvidenceSource} participant adapters per tenant application.
 * Dynamically builds sources from configured {@link ParticipantConfigEntity} records,
 * falling back to the default registered sources for 'default_app' or unconfigured tenants.
 */
@Component
public class TenantParticipantRegistry {

    private static final Logger log = LoggerFactory.getLogger(TenantParticipantRegistry.class);

    private final ParticipantConfigRepository participantConfigRepository;
    private final EvidenceSourceRegistry defaultRegistry;

    public TenantParticipantRegistry(
            ParticipantConfigRepository participantConfigRepository,
            EvidenceSourceRegistry defaultRegistry) {
        this.participantConfigRepository = participantConfigRepository;
        this.defaultRegistry = defaultRegistry;
    }

    /**
     * Resolves all active evidence sources for the specified tenant.
     *
     * @param appId the tenant application identifier
     * @return unmodifiable collection of evidence sources
     */
    public Collection<EvidenceSource> getSourcesForApp(String appId) {
        String effectiveAppId = (appId != null && !appId.isBlank()) ? appId : "default_app";

        List<ParticipantConfigEntity> configs = participantConfigRepository.findByAppId(effectiveAppId);
        if (configs != null && !configs.isEmpty()) {
            List<EvidenceSource> dynamicSources = new ArrayList<>();
            for (ParticipantConfigEntity config : configs) {
                dynamicSources.add(new DynamicParticipantEvidenceSource(config));
            }
            log.debug("Resolved {} dynamic participant source(s) for tenant '{}'", dynamicSources.size(), effectiveAppId);
            return Collections.unmodifiableList(dynamicSources);
        }

        // Backward-compatible fallback for default reference tenant or simulation fixtures
        return defaultRegistry.getAllSources();
    }
}
