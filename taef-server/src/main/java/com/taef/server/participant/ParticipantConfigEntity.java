package com.taef.server.participant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * JPA entity mapping participant adapter configurations per application tenant.
 */
@Entity
@Table(
        name = "participant_configs",
        uniqueConstraints = @UniqueConstraint(name = "uq_app_participant", columnNames = {"app_id", "participant_id"})
)
public class ParticipantConfigEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "config_id")
    private Long configId;

    @Column(name = "app_id", nullable = false, length = 50)
    private String appId;

    @Column(name = "participant_id", nullable = false, length = 50)
    private String participantId;

    @Column(name = "base_url", nullable = false, length = 255)
    private String baseUrl;

    @Column(name = "status_query_path", nullable = false, length = 255)
    private String statusQueryPath;

    @Column(name = "recovery_action_path", length = 255)
    private String recoveryActionPath;

    @Column(name = "supported_actions", nullable = false, length = 255)
    private String supportedActions;

    @Column(name = "initial_reliability", nullable = false)
    private double initialReliability;

    @Column(name = "timeout_ms", nullable = false)
    private int timeoutMs;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public ParticipantConfigEntity() {
    }

    public ParticipantConfigEntity(
            String appId,
            String participantId,
            String baseUrl,
            String statusQueryPath,
            String recoveryActionPath,
            String supportedActions,
            double initialReliability,
            int timeoutMs) {
        this.appId = appId;
        this.participantId = participantId;
        this.baseUrl = baseUrl != null ? baseUrl.replaceAll("/+$", "") : "";
        this.statusQueryPath = statusQueryPath != null ? statusQueryPath : "";
        this.recoveryActionPath = recoveryActionPath;
        this.supportedActions = supportedActions != null && !supportedActions.isBlank()
                ? supportedActions.toUpperCase().trim()
                : "CONFIRM,CANCEL";
        this.initialReliability = initialReliability > 0.0 ? initialReliability : 0.8;
        this.timeoutMs = timeoutMs > 0 ? timeoutMs : 3000;
        this.createdAt = Instant.now();
    }

    public boolean supportsAction(String action) {
        if (action == null || supportedActions == null) {
            return false;
        }
        Set<String> actions = getSupportedActionSet();
        return actions.contains(action.toUpperCase().trim());
    }

    public Set<String> getSupportedActionSet() {
        if (supportedActions == null || supportedActions.isBlank()) {
            return Collections.emptySet();
        }
        return Arrays.stream(supportedActions.split(","))
                .map(String::trim)
                .map(String::toUpperCase)
                .collect(Collectors.toSet());
    }

    // Getters and Setters

    public Long getConfigId() {
        return configId;
    }

    public String getAppId() {
        return appId;
    }

    public void setAppId(String appId) {
        this.appId = appId;
    }

    public String getParticipantId() {
        return participantId;
    }

    public void setParticipantId(String participantId) {
        this.participantId = participantId;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl != null ? baseUrl.replaceAll("/+$", "") : "";
    }

    public String getStatusQueryPath() {
        return statusQueryPath;
    }

    public void setStatusQueryPath(String statusQueryPath) {
        this.statusQueryPath = statusQueryPath;
    }

    public String getRecoveryActionPath() {
        return recoveryActionPath;
    }

    public void setRecoveryActionPath(String recoveryActionPath) {
        this.recoveryActionPath = recoveryActionPath;
    }

    public String getSupportedActions() {
        return supportedActions;
    }

    public void setSupportedActions(String supportedActions) {
        this.supportedActions = supportedActions != null ? supportedActions.toUpperCase().trim() : "CONFIRM,CANCEL";
    }

    public double getInitialReliability() {
        return initialReliability;
    }

    public void setInitialReliability(double initialReliability) {
        this.initialReliability = initialReliability;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
