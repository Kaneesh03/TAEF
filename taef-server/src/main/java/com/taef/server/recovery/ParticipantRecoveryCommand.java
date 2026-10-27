package com.taef.server.recovery;

import java.util.Objects;

/**
 * Immutable command encapsulating a recovery action dispatch intent for a specific participant.
 */
public record ParticipantRecoveryCommand(
        String appId,
        String transactionId,
        String participantId,
        ParticipantRecoveryAction action,
        String idempotencyKey
) {
    public ParticipantRecoveryCommand {
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(transactionId, "transactionId must not be null");
        Objects.requireNonNull(participantId, "participantId must not be null");
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
    }
}
