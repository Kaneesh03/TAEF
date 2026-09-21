package com.taef.server.evidence.source;

import com.taef.core.model.Evidence;
import com.taef.core.model.ReportedState;
import com.taef.core.spi.EvidenceSource;
import com.taef.server.evidence.EvidenceSourceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.Map;

/**
 * Base class for HTTP-based {@link EvidenceSource} implementations querying simulator services.
 */
public abstract class AbstractHttpEvidenceSource implements EvidenceSource {

    private static final Logger log = LoggerFactory.getLogger(AbstractHttpEvidenceSource.class);

    private final String sourceId;
    private final String path;
    private final String baseUrl;
    private final RestClient restClient;
    private volatile double reliabilityScore;

    protected AbstractHttpEvidenceSource(
            String sourceId,
            String path,
            String baseUrl,
            double initialReliability,
            RestClient restClient) {
        this.sourceId = sourceId;
        this.path = path;
        this.baseUrl = baseUrl != null ? baseUrl.replaceAll("/+$", "") : "";
        this.reliabilityScore = initialReliability;
        this.restClient = restClient != null ? restClient : RestClient.create();
    }

    @Override
    public String getSourceId() {
        return sourceId;
    }

    @Override
    public double getReliabilityScore() {
        return reliabilityScore;
    }

    @Override
    public synchronized void updateReliability(boolean wasCorrect) {
        if (wasCorrect) {
            this.reliabilityScore = Math.min(1.0, this.reliabilityScore + 0.02);
        } else {
            this.reliabilityScore = Math.max(0.0, this.reliabilityScore - 0.05);
        }
    }

    @Override
    public Evidence query(String transactionId) {
        String uri = baseUrl + "/" + path + "/" + transactionId + "/status";
        try {
            Map<String, Object> response = restClient.get()
                    .uri(uri)
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {});

            String statusStr = response != null && response.get("status") != null
                    ? response.get("status").toString().trim().toUpperCase()
                    : "UNKNOWN";

            ReportedState reportedState = mapStatusToReportedState(statusStr);
            return new Evidence(sourceId, transactionId, reportedState, Instant.now(), reliabilityScore);
        } catch (Exception ex) {
            // Source communication failure is distinct from reported business state
            log.warn("Communication failure querying {} at {}: {}", sourceId, uri, ex.getMessage());
            throw new EvidenceSourceException("Failed to query " + sourceId + " at " + uri + ": " + ex.getMessage(), ex);
        }
    }

    protected ReportedState mapStatusToReportedState(String status) {
        if (status == null) {
            return ReportedState.UNKNOWN;
        }
        return switch (status) {
            case "SUCCESS" -> ReportedState.SUCCESS;
            case "FAILED" -> ReportedState.FAILED;
            default -> ReportedState.UNKNOWN; // TIMEOUT, UNKNOWN, or unexpected status
        };
    }

    public String getBaseUrl() {
        return baseUrl;
    }
}
