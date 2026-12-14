package com.taef.server.recovery;

import com.taef.core.model.RecoveryDecisionType;
import com.taef.server.participant.ParticipantConfigEntity;
import com.taef.server.participant.ParticipantConfigRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Dispatches transactional recovery actions (CONFIRM, CANCEL, COMPENSATE) to downstream participant
 * microservices.
 *
 * <p>Key Guarantees:
 * <ul>
 *   <li><b>Contract-Driven Validation:</b> Validates target actions against the participant's declared
 *       {@code supported_actions} before dispatching. Never blindly sends unverified actions.</li>
 *   <li><b>Stable Idempotency:</b> Always attaches a deterministic, immutable {@code Idempotency-Key}
 *       header and payload across retries ({@code taef-rec-{appId}-{txId}-{participantId}-{action}}).</li>
 *   <li><b>Worker Decoupling:</b> Operates purely on explicit {@code appId} and {@code transactionId}
 *       arguments without depending on HTTP {@code TenantContext}.</li>
 * </ul>
 */
@Service
public class ParticipantRecoveryDispatcher {

    private static final Logger log = LoggerFactory.getLogger(ParticipantRecoveryDispatcher.class);

    private final ParticipantConfigRepository participantConfigRepository;
    private final RestClient customRestClient;

    @Autowired
    public ParticipantRecoveryDispatcher(ParticipantConfigRepository participantConfigRepository) {
        this(participantConfigRepository, null);
    }

    public ParticipantRecoveryDispatcher(
            ParticipantConfigRepository participantConfigRepository,
            RestClient customRestClient) {
        this.participantConfigRepository = Objects.requireNonNull(participantConfigRepository, "participantConfigRepository must not be null");
        this.customRestClient = customRestClient;
    }

    /**
     * Builds a deterministic idempotency key that remains identical across retries.
     */
    public String buildIdempotencyKey(String appId, String transactionId, String participantId, ParticipantRecoveryAction action) {
        String cleanApp = appId != null ? appId.trim().toLowerCase() : "default";
        String cleanTx = transactionId != null ? transactionId.trim() : "unknown";
        String cleanPart = participantId != null ? participantId.trim().toLowerCase() : "unknown";
        String cleanAction = action != null ? action.name().toLowerCase() : "action";
        return String.format("taef-rec-%s-%s-%s-%s", cleanApp, cleanTx, cleanPart, cleanAction);
    }

    /**
     * Dispatches recovery actions to all configured participants for a given tenant transaction.
     *
     * @param appId tenant application ID
     * @param transactionId transaction identifier
     * @param decision recovery decision type (COMMIT, ROLLBACK, WAIT, ESCALATE)
     * @return list of participant recovery execution results
     */
    public List<ParticipantRecoveryResult> dispatchRecovery(
            String appId,
            String transactionId,
            RecoveryDecisionType decision) {

        if (decision == null || decision == RecoveryDecisionType.WAIT || decision == RecoveryDecisionType.MANUAL_ESCALATION) {
            log.debug("Skipping participant recovery dispatch for transaction {} with decision {}", transactionId, decision);
            return Collections.emptyList();
        }

        String effectiveAppId = (appId != null && !appId.isBlank()) ? appId : "default_app";
        List<ParticipantConfigEntity> configs = participantConfigRepository.findByAppId(effectiveAppId);

        if (configs == null || configs.isEmpty()) {
            log.debug("No participant configurations found for tenant '{}'; skipping participant dispatch", effectiveAppId);
            return Collections.emptyList();
        }

        List<ParticipantRecoveryResult> results = new ArrayList<>();

        for (ParticipantConfigEntity config : configs) {
            ParticipantRecoveryResult result = dispatchForParticipant(config, effectiveAppId, transactionId, decision);
            results.add(result);
        }

        return Collections.unmodifiableList(results);
    }

    /**
     * Evaluates the appropriate recovery action for a single participant and dispatches it.
     */
    public ParticipantRecoveryResult dispatchForParticipant(
            ParticipantConfigEntity config,
            String appId,
            String transactionId,
            RecoveryDecisionType decision) {

        String participantId = config.getParticipantId();

        // 1. Check if participant has a recovery endpoint configured
        if (config.getRecoveryActionPath() == null || config.getRecoveryActionPath().isBlank()) {
            log.info("Participant '{}' has no recoveryActionPath; skipping dispatch", participantId);
            return ParticipantRecoveryResult.skipped(participantId, ParticipantRecoveryAction.CONFIRM, "No recoveryActionPath configured");
        }

        // 2. Map decision to participant action based on participant contract
        Optional<ParticipantRecoveryAction> selectedAction = resolveActionForParticipant(config, decision);
        if (selectedAction.isEmpty()) {
            String errorMsg = String.format("Participant '%s' does not support required action for decision %s (supported: %s)",
                    participantId, decision, config.getSupportedActions());
            log.warn(errorMsg);
            return ParticipantRecoveryResult.failure(participantId,
                    (decision == RecoveryDecisionType.VERIFY_SUCCESS ? ParticipantRecoveryAction.CONFIRM : ParticipantRecoveryAction.CANCEL),
                    "none", 400, errorMsg);
        }

        ParticipantRecoveryAction action = selectedAction.get();
        String idempotencyKey = buildIdempotencyKey(appId, transactionId, participantId, action);
        ParticipantRecoveryCommand command = new ParticipantRecoveryCommand(appId, transactionId, participantId, action, idempotencyKey);

        return executeDispatch(config, command);
    }

    Optional<ParticipantRecoveryAction> resolveActionForParticipant(
            ParticipantConfigEntity config,
            RecoveryDecisionType decision) {
        if (decision == RecoveryDecisionType.VERIFY_SUCCESS) {
            return config.supportsAction("CONFIRM")
                    ? Optional.of(ParticipantRecoveryAction.CONFIRM)
                    : Optional.empty();
        } else if (decision == RecoveryDecisionType.VERIFY_FAILURE) {
            if (config.supportsAction("CANCEL")) {
                return Optional.of(ParticipantRecoveryAction.CANCEL);
            }
            if (config.supportsAction("COMPENSATE")) {
                return Optional.of(ParticipantRecoveryAction.COMPENSATE);
            }
            return Optional.empty();
        }
        return Optional.empty();
    }

    ParticipantRecoveryResult executeDispatch(ParticipantConfigEntity config, ParticipantRecoveryCommand command) {
        String fullUri = resolveFullUri(config.getBaseUrl(), config.getRecoveryActionPath(), command.transactionId());

        RestClient client = getRestClient(config.getTimeoutMs());

        Map<String, Object> payload = Map.of(
                "transactionId", command.transactionId(),
                "appId", command.appId(),
                "participantId", command.participantId(),
                "action", command.action().name(),
                "idempotencyKey", command.idempotencyKey()
        );

        log.info("Dispatching recovery action {} to participant '{}' at {} (idempotencyKey={})",
                command.action(), command.participantId(), fullUri, command.idempotencyKey());

        try {
            var response = client.post()
                    .uri(fullUri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Idempotency-Key", command.idempotencyKey())
                    .header("X-TAEF-Tenant", command.appId())
                    .body(payload)
                    .retrieve()
                    .toEntity(Acknowledgement.class);

            int status = response.getStatusCode().value();
            Acknowledgement ack = response.getBody();
            if (status != 204 && (status != 200 || ack == null || !ack.matches(command))) {
                return ParticipantRecoveryResult.failure(command.participantId(), command.action(),
                        command.idempotencyKey(), status, "Missing or mismatched final acknowledgement");
            }

            log.info("Successfully dispatched recovery action {} to participant '{}'", command.action(), command.participantId());
            return ParticipantRecoveryResult.success(
                    command.participantId(), command.action(), command.idempotencyKey(), status, "Action acknowledged"
            );
        } catch (RestClientResponseException ex) {
            int statusCode = ex.getStatusCode().value();
            log.error("Participant '{}' returned HTTP error {} on recovery dispatch: {}",
                    command.participantId(), statusCode, ex.getResponseBodyAsString());
            return ParticipantRecoveryResult.failure(
                    command.participantId(), command.action(), command.idempotencyKey(), statusCode,
                    "HTTP " + statusCode + ": " + ex.getMessage()
            );
        } catch (Exception ex) {
            log.error("Failed to dispatch recovery action to participant '{}' at {}: {}",
                    command.participantId(), fullUri, ex.getMessage(), ex);
            return ParticipantRecoveryResult.failure(
                    command.participantId(), command.action(), command.idempotencyKey(), 500,
                    "Dispatch failure: " + ex.getMessage()
            );
        }
    }

    record Acknowledgement(String idempotencyKey, String action, String status) {
        boolean matches(ParticipantRecoveryCommand command) {
            if (!command.idempotencyKey().equals(idempotencyKey) || !command.action().name().equals(action)
                    || status == null) return false;
            return switch (command.action()) {
                case CONFIRM -> java.util.Set.of("SUCCESS", "CONFIRMED", "COMMITTED").contains(status);
                case CANCEL -> java.util.Set.of("CANCELLED", "RELEASED").contains(status);
                case COMPENSATE -> java.util.Set.of("COMPENSATED", "RELEASED", "CANCELLED").contains(status);
            };
        }
    }

    private RestClient getRestClient(int timeoutMs) {
        if (customRestClient != null) {
            return customRestClient;
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(timeoutMs > 0 ? timeoutMs : 3000));
        factory.setReadTimeout(Duration.ofMillis(timeoutMs > 0 ? timeoutMs : 3000));
        return RestClient.builder().requestFactory(factory).build();
    }

    private String resolveFullUri(String baseUrl, String actionPath, String transactionId) {
        String base = baseUrl != null ? baseUrl.replaceAll("/+$", "") : "";
        String path = actionPath != null ? actionPath : "";

        String resolvedPath;
        if (path.contains("{transactionId}")) {
            resolvedPath = path.replace("{transactionId}", transactionId);
        } else if (path.endsWith("/" + transactionId)) {
            resolvedPath = path;
        } else {
            String sanitized = path.replaceAll("/+$", "");
            resolvedPath = sanitized.isEmpty() ? "/" + transactionId : sanitized + "/" + transactionId;
        }

        return base + (resolvedPath.startsWith("/") ? resolvedPath : "/" + resolvedPath);
    }
}
