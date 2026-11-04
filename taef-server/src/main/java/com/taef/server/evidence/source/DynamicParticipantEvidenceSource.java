package com.taef.server.evidence.source;

import com.taef.core.model.Evidence;
import com.taef.core.model.ReportedState;
import com.taef.core.spi.EvidenceSource;
import com.taef.server.evidence.EvidenceSourceException;
import com.taef.server.participant.ParticipantConfigEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * Dynamic {@link EvidenceSource} constructed from a tenant's {@link ParticipantConfigEntity}.
 * Safely queries external participant REST endpoints for transaction status evidence.
 */
public class DynamicParticipantEvidenceSource implements EvidenceSource {

    private static final Logger log = LoggerFactory.getLogger(DynamicParticipantEvidenceSource.class);

    private final String participantId;
    private final String sourceId;
    private final String baseUrl;
    private final String statusQueryPath;
    private final RestClient restClient;
    private volatile double reliabilityScore;

    public DynamicParticipantEvidenceSource(ParticipantConfigEntity config) {
        this(config, null);
    }

    public DynamicParticipantEvidenceSource(ParticipantConfigEntity config, RestClient customRestClient) {
        this.participantId = config.getParticipantId();
        this.sourceId = (config.getAppId() != null && !config.getAppId().isBlank())
                ? config.getAppId() + ":" + config.getParticipantId()
                : config.getParticipantId();
        this.baseUrl = config.getBaseUrl() != null ? config.getBaseUrl().replaceAll("/+$", "") : "";
        this.statusQueryPath = config.getStatusQueryPath() != null ? config.getStatusQueryPath() : "";
        this.reliabilityScore = config.getInitialReliability();

        if (customRestClient != null) {
            this.restClient = customRestClient;
        } else {
            SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
            requestFactory.setConnectTimeout(Duration.ofMillis(config.getTimeoutMs()));
            requestFactory.setReadTimeout(Duration.ofMillis(config.getTimeoutMs()));
            this.restClient = RestClient.builder()
                    .requestFactory(requestFactory)
                    .build();
        }
    }

    @Override
    public String getSourceId() {
        return sourceId;
    }

    public String getParticipantId() {
        return participantId;
    }

    @Override
    public double getReliabilityScore() {
        return reliabilityScore;
    }

    /**
     * Retained as a documented no-op for backward compatibility with the {@link EvidenceSource} SPI.
     * The database (evidence_sources table) is the single source of truth for adaptive reliability,
     * managed atomically by {@code ReliabilityLearningService}.
     */
    @Override
    public synchronized void updateReliability(boolean wasCorrect) {
        // No-op: DB is the single source of truth for adaptive reliability
    }

    @Override
    public Evidence query(String transactionId) {
        String resolvedPath;
        if (statusQueryPath.contains("{transactionId}")) {
            resolvedPath = statusQueryPath.replace("{transactionId}", transactionId);
        } else if (statusQueryPath.endsWith("/" + transactionId)) {
            resolvedPath = statusQueryPath;
        } else {
            String sanitized = statusQueryPath.replaceAll("/+$", "");
            resolvedPath = sanitized + "/" + transactionId;
        }

        String fullUri = baseUrl + (resolvedPath.startsWith("/") ? resolvedPath : "/" + resolvedPath);

        try {
            Map<String, Object> response = restClient.get()
                    .uri(fullUri)
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {});

            String statusStr = response != null && response.get("status") != null
                    ? response.get("status").toString().trim().toUpperCase()
                    : "UNKNOWN";

            ReportedState reportedState = mapStatusToReportedState(statusStr);
            return new Evidence(sourceId, transactionId, reportedState, Instant.now(), reliabilityScore);
        } catch (Exception ex) {
            log.warn("Dynamic participant '{}' query failed at {}: {}", sourceId, fullUri, ex.getMessage());
            throw new EvidenceSourceException("Failed to query participant '" + sourceId + "' at " + fullUri + ": " + ex.getMessage(), ex);
        }
    }

    protected ReportedState mapStatusToReportedState(String status) {
        if (status == null) {
            return ReportedState.UNKNOWN;
        }
        return switch (status) {
            case "SUCCESS", "CONFIRMED", "COMMITTED" -> ReportedState.SUCCESS;
            case "FAILED", "CANCELLED", "ABORTED" -> ReportedState.FAILED;
            default -> ReportedState.UNKNOWN;
        };
    }
}
