package com.taef.client;

import com.taef.server.api.v1.dto.CreateTransactionV1Request;
import com.taef.server.api.v1.dto.CreateTransactionV1Response;
import com.taef.server.api.v1.dto.ParticipantConfigV1Response;
import com.taef.server.api.v1.dto.RegisterParticipantV1Request;
import com.taef.server.api.v1.dto.ReportAmbiguousV1Request;
import com.taef.server.api.v1.dto.ReportAmbiguousV1Response;
import com.taef.server.api.v1.dto.TransactionStatusV1Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Lightweight, framework-agnostic client library (SDK) for external applications
 * to integrate with TAEF Distributed Transaction Recovery Middleware.
 *
 * <p>Handles:
 * <ul>
 *   <li>Bearer API key authentication</li>
 *   <li>Transaction registration and correlation</li>
 *   <li>Ambiguous timeout / fault reporting</li>
 *   <li>On-demand recovery evaluation</li>
 *   <li>Audit timeline queries</li>
 *   <li>Dynamic participant adapter registration</li>
 * </ul>
 */
public class TaefMiddlewareClient {

    private static final Logger log = LoggerFactory.getLogger(TaefMiddlewareClient.class);

    private final String baseUrl;
    private final String apiKey;
    private final RestClient restClient;

    public TaefMiddlewareClient(String baseUrl, String apiKey) {
        this(baseUrl, apiKey, null);
    }

    public TaefMiddlewareClient(String baseUrl, String apiKey, RestClient customRestClient) {
        this.baseUrl = (baseUrl != null ? baseUrl.replaceAll("/+$", "") : "");
        this.apiKey = Objects.requireNonNull(apiKey, "apiKey must not be null");

        if (customRestClient != null) {
            this.restClient = customRestClient;
        } else {
            this.restClient = RestClient.builder()
                    .baseUrl(this.baseUrl)
                    .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + this.apiKey)
                    .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .build();
        }
    }

    /**
     * Registers a distributed transaction with TAEF middleware.
     *
     * @param externalReferenceId unique reference ID in the caller's system (e.g. order ID)
     * @param resourceLocks list of resource locks to track (e.g. ["stock:SKU-123"])
     * @param participantIds list of participant IDs participating in this transaction
     * @return registration response containing the TAEF transaction ID and RUNNING status
     */
    public CreateTransactionV1Response registerTransaction(
            String externalReferenceId,
            List<String> resourceLocks,
            List<String> participantIds) {
        return registerTransaction(new CreateTransactionV1Request(externalReferenceId, resourceLocks, participantIds));
    }

    /**
     * Registers a distributed transaction using a request DTO.
     */
    public CreateTransactionV1Response registerTransaction(CreateTransactionV1Request request) {
        try {
            return restClient.post()
                    .uri("/api/v1/transactions")
                    .body(request)
                    .retrieve()
                    .body(CreateTransactionV1Response.class);
        } catch (RestClientResponseException ex) {
            throw new TaefClientException(ex.getStatusCode().value(), ex.getStatusText(), ex.getResponseBodyAsString());
        } catch (Exception ex) {
            throw new TaefClientException("Failed to register transaction with TAEF: " + ex.getMessage(), ex);
        }
    }

    /**
     * Reports an ambiguous outcome (e.g. network timeout or 504 Gateway Timeout from a participant)
     * to TAEF, transitioning the transaction to IN_DOUBT and triggering autonomous recovery.
     *
     * @param transactionId TAEF transaction UUID
     * @param reason explanation of the ambiguous condition
     * @param reportingParticipantId ID of the participant that timed out or failed
     * @return response confirming scheduling of recovery evaluation
     */
    public ReportAmbiguousV1Response reportAmbiguous(
            String transactionId,
            String reason,
            String reportingParticipantId) {
        try {
            return restClient.post()
                    .uri("/api/v1/transactions/{id}/ambiguous", transactionId)
                    .body(new ReportAmbiguousV1Request(reason, reportingParticipantId))
                    .retrieve()
                    .body(ReportAmbiguousV1Response.class);
        } catch (RestClientResponseException ex) {
            throw new TaefClientException(ex.getStatusCode().value(), ex.getStatusText(), ex.getResponseBodyAsString());
        } catch (Exception ex) {
            throw new TaefClientException("Failed to report ambiguous state to TAEF: " + ex.getMessage(), ex);
        }
    }

    /**
     * Retrieves the current lifecycle and recovery status of a transaction.
     *
     * @param transactionId TAEF transaction UUID
     * @return status response
     */
    public TransactionStatusV1Response getTransactionStatus(String transactionId) {
        try {
            return restClient.get()
                    .uri("/api/v1/transactions/{id}", transactionId)
                    .retrieve()
                    .body(TransactionStatusV1Response.class);
        } catch (RestClientResponseException ex) {
            throw new TaefClientException(ex.getStatusCode().value(), ex.getStatusText(), ex.getResponseBodyAsString());
        } catch (Exception ex) {
            throw new TaefClientException("Failed to get transaction status from TAEF: " + ex.getMessage(), ex);
        }
    }

    /**
     * Triggers on-demand autonomous recovery execution for an in-doubt transaction.
     *
     * @param transactionId TAEF transaction UUID
     * @return recovery result map
     */
    public Map<String, Object> triggerRecovery(String transactionId) {
        try {
            return restClient.post()
                    .uri("/api/v1/transactions/{id}/recovery/trigger", transactionId)
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {});
        } catch (RestClientResponseException ex) {
            throw new TaefClientException(ex.getStatusCode().value(), ex.getStatusText(), ex.getResponseBodyAsString());
        } catch (Exception ex) {
            throw new TaefClientException("Failed to trigger recovery on TAEF: " + ex.getMessage(), ex);
        }
    }

    /**
     * Retrieves the complete chronological audit timeline for a transaction.
     *
     * @param transactionId TAEF transaction UUID
     * @return audit timeline map
     */
    public Map<String, Object> getAuditTimeline(String transactionId) {
        try {
            return restClient.get()
                    .uri("/api/v1/transactions/{id}/audit", transactionId)
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {});
        } catch (RestClientResponseException ex) {
            throw new TaefClientException(ex.getStatusCode().value(), ex.getStatusText(), ex.getResponseBodyAsString());
        } catch (Exception ex) {
            throw new TaefClientException("Failed to get audit timeline from TAEF: " + ex.getMessage(), ex);
        }
    }

    /**
     * Registers or updates a participant configuration for this tenant application.
     */
    public ParticipantConfigV1Response registerParticipant(RegisterParticipantV1Request request) {
        try {
            return restClient.post()
                    .uri("/api/v1/participants")
                    .body(request)
                    .retrieve()
                    .body(ParticipantConfigV1Response.class);
        } catch (RestClientResponseException ex) {
            throw new TaefClientException(ex.getStatusCode().value(), ex.getStatusText(), ex.getResponseBodyAsString());
        } catch (Exception ex) {
            throw new TaefClientException("Failed to register participant with TAEF: " + ex.getMessage(), ex);
        }
    }

    /**
     * Lists all participant configurations registered for this tenant application.
     */
    public List<ParticipantConfigV1Response> listParticipants() {
        try {
            return restClient.get()
                    .uri("/api/v1/participants")
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<ParticipantConfigV1Response>>() {});
        } catch (RestClientResponseException ex) {
            throw new TaefClientException(ex.getStatusCode().value(), ex.getStatusText(), ex.getResponseBodyAsString());
        } catch (Exception ex) {
            throw new TaefClientException("Failed to list participants from TAEF: " + ex.getMessage(), ex);
        }
    }

    /**
     * Retrieves a single participant configuration.
     */
    public ParticipantConfigV1Response getParticipant(String participantId) {
        try {
            return restClient.get()
                    .uri("/api/v1/participants/{participantId}", participantId)
                    .retrieve()
                    .body(ParticipantConfigV1Response.class);
        } catch (RestClientResponseException ex) {
            throw new TaefClientException(ex.getStatusCode().value(), ex.getStatusText(), ex.getResponseBodyAsString());
        } catch (Exception ex) {
            throw new TaefClientException("Failed to get participant from TAEF: " + ex.getMessage(), ex);
        }
    }

    /**
     * Deletes a participant configuration.
     */
    public void deleteParticipant(String participantId) {
        try {
            restClient.delete()
                    .uri("/api/v1/participants/{participantId}", participantId)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            throw new TaefClientException(ex.getStatusCode().value(), ex.getStatusText(), ex.getResponseBodyAsString());
        } catch (Exception ex) {
            throw new TaefClientException("Failed to delete participant from TAEF: " + ex.getMessage(), ex);
        }
    }

    public String getBaseUrl() {
        return baseUrl;
    }
}

