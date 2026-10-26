package com.taef.server.api.v1;

import com.taef.server.api.v1.dto.ParticipantConfigV1Response;
import com.taef.server.api.v1.dto.RegisterParticipantV1Request;
import com.taef.server.participant.ParticipantConfigEntity;
import com.taef.server.participant.ParticipantConfigRepository;
import com.taef.server.security.SSRFProtectionEngine;
import com.taef.server.security.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Public REST API for tenant participant registration and management.
 * All operations are tenant-scoped via the authenticated Bearer token.
 */
@RestController
@RequestMapping("/api/v1/participants")
public class ParticipantConfigController {

    private static final Logger log = LoggerFactory.getLogger(ParticipantConfigController.class);

    private final ParticipantConfigRepository participantConfigRepository;
    private final SSRFProtectionEngine ssrfProtectionEngine;

    public ParticipantConfigController(
            ParticipantConfigRepository participantConfigRepository,
            SSRFProtectionEngine ssrfProtectionEngine) {
        this.participantConfigRepository = participantConfigRepository;
        this.ssrfProtectionEngine = ssrfProtectionEngine;
    }

    /**
     * Registers or updates a participant configuration for the calling tenant.
     * Enforces SSRF validation on the baseUrl.
     */
    @PostMapping
    @Transactional
    public ResponseEntity<ParticipantConfigV1Response> registerOrUpdateParticipant(
            @RequestBody RegisterParticipantV1Request request) {
        String appId = getRequiredTenant();

        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        if (request.participantId() == null || request.participantId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "participantId is required");
        }
        if (request.baseUrl() == null || request.baseUrl().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "baseUrl is required");
        }
        if (request.statusQueryPath() == null || request.statusQueryPath().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "statusQueryPath is required");
        }
        if (request.initialReliability() != null && (request.initialReliability() <= 0.0 || request.initialReliability() > 1.0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "initialReliability must be between 0.01 and 1.0");
        }
        if (request.timeoutMs() != null && request.timeoutMs() < 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "timeoutMs must be at least 100ms");
        }

        // Defense-in-depth: Validate participant baseUrl against SSRF exploits
        ssrfProtectionEngine.validateUrl(request.baseUrl());

        double initialReliability = request.initialReliability() != null ? request.initialReliability() : 0.8;
        int timeoutMs = request.timeoutMs() != null ? request.timeoutMs() : 3000;
        String supportedActions = request.supportedActions() != null && !request.supportedActions().isBlank()
                ? request.supportedActions()
                : "CONFIRM,CANCEL";

        ParticipantConfigEntity entity = participantConfigRepository
                .findByAppIdAndParticipantId(appId, request.participantId())
                .orElseGet(() -> new ParticipantConfigEntity(
                        appId,
                        request.participantId(),
                        request.baseUrl(),
                        request.statusQueryPath(),
                        request.recoveryActionPath(),
                        supportedActions,
                        initialReliability,
                        timeoutMs
                ));

        entity.setBaseUrl(request.baseUrl());
        entity.setStatusQueryPath(request.statusQueryPath());
        entity.setRecoveryActionPath(request.recoveryActionPath());
        entity.setSupportedActions(supportedActions);
        entity.setInitialReliability(initialReliability);
        entity.setTimeoutMs(timeoutMs);

        ParticipantConfigEntity saved = participantConfigRepository.save(entity);
        log.info("Registered/updated participant '{}' for tenant '{}' at {}", saved.getParticipantId(), appId, saved.getBaseUrl());

        return ResponseEntity.status(HttpStatus.CREATED).body(ParticipantConfigV1Response.fromEntity(saved));
    }

    /**
     * Lists all registered participant configurations for the calling tenant.
     */
    @GetMapping
    public ResponseEntity<List<ParticipantConfigV1Response>> listParticipants() {
        String appId = getRequiredTenant();
        List<ParticipantConfigV1Response> list = participantConfigRepository.findByAppId(appId)
                .stream()
                .map(ParticipantConfigV1Response::fromEntity)
                .toList();

        return ResponseEntity.ok(list);
    }

    /**
     * Retrieves a single participant configuration for the calling tenant.
     * Enforces information hiding: returns 404 if participant does not exist or belongs to another tenant.
     */
    @GetMapping("/{participantId}")
    public ResponseEntity<ParticipantConfigV1Response> getParticipant(@PathVariable String participantId) {
        String appId = getRequiredTenant();
        ParticipantConfigEntity entity = participantConfigRepository
                .findByAppIdAndParticipantId(appId, participantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Participant not found: " + participantId));

        return ResponseEntity.ok(ParticipantConfigV1Response.fromEntity(entity));
    }

    /**
     * Deletes a participant configuration for the calling tenant.
     */
    @DeleteMapping("/{participantId}")
    @Transactional
    public ResponseEntity<Void> deleteParticipant(@PathVariable String participantId) {
        String appId = getRequiredTenant();
        if (!participantConfigRepository.existsByAppIdAndParticipantId(appId, participantId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Participant not found: " + participantId);
        }

        participantConfigRepository.deleteByAppIdAndParticipantId(appId, participantId);
        log.info("Deleted participant '{}' for tenant '{}'", participantId, appId);
        return ResponseEntity.noContent().build();
    }

    private String getRequiredTenant() {
        String appId = TenantContext.getCurrentTenant();
        if (appId == null || appId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Tenant authentication required");
        }
        return appId;
    }
}
