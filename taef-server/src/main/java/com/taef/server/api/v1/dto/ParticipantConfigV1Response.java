package com.taef.server.api.v1.dto;

import com.taef.server.participant.ParticipantConfigEntity;

import java.time.Instant;
import java.util.Set;

public record ParticipantConfigV1Response(
        String participantId,
        String baseUrl,
        String statusQueryPath,
        String recoveryActionPath,
        Set<String> supportedActions,
        double initialReliability,
        int timeoutMs,
        Instant createdAt
) {
    public static ParticipantConfigV1Response fromEntity(ParticipantConfigEntity entity) {
        return new ParticipantConfigV1Response(
                entity.getParticipantId(),
                entity.getBaseUrl(),
                entity.getStatusQueryPath(),
                entity.getRecoveryActionPath(),
                entity.getSupportedActionSet(),
                entity.getInitialReliability(),
                entity.getTimeoutMs(),
                entity.getCreatedAt()
        );
    }
}
