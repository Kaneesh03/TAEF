package com.taef.server.recovery;

import java.time.Instant;

/**
 * Immutable outcome record of a participant recovery action dispatch.
 */
public record ParticipantRecoveryResult(
        String participantId,
        ParticipantRecoveryAction action,
        String idempotencyKey,
        boolean success,
        int httpStatusCode,
        String message,
        Instant timestamp
) {
    public static ParticipantRecoveryResult success(
            String participantId,
            ParticipantRecoveryAction action,
            String idempotencyKey,
            int httpStatusCode,
            String message) {
        return new ParticipantRecoveryResult(participantId, action, idempotencyKey, true, httpStatusCode, message, Instant.now());
    }

    public static ParticipantRecoveryResult failure(
            String participantId,
            ParticipantRecoveryAction action,
            String idempotencyKey,
            int httpStatusCode,
            String message) {
        return new ParticipantRecoveryResult(participantId, action, idempotencyKey, false, httpStatusCode, message, Instant.now());
    }

    public static ParticipantRecoveryResult skipped(
            String participantId,
            ParticipantRecoveryAction action,
            String reason) {
        return new ParticipantRecoveryResult(participantId, action, "none", true, 204, "Skipped: " + reason, Instant.now());
    }
}
