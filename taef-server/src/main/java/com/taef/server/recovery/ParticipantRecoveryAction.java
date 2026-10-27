package com.taef.server.recovery;

/**
 * Supported transactional recovery actions that can be dispatched to participant services.
 */
public enum ParticipantRecoveryAction {
    CONFIRM,
    CANCEL,
    COMPENSATE
}
