package com.taef.core.model;

public enum TransactionState {
    CREATED,
    RUNNING,
    IN_DOUBT,
    RECOVERY_REQUIRED,
    VERIFIED_SUCCESS,
    VERIFIED_FAILURE,
    MANUAL_ESCALATION,
    COMPLETED,
    COMPENSATED
}
