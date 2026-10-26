package com.taef.server.api.v1.dto;

public record RegisterParticipantV1Request(
        String participantId,
        String baseUrl,
        String statusQueryPath,
        String recoveryActionPath,
        String supportedActions,
        Double initialReliability,
        Integer timeoutMs
) {
}
