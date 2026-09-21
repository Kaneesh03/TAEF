package com.taef.core.engine;

import com.taef.core.model.TransactionState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("StateTransitionValidator")
class StateTransitionValidatorTest {

    // -------------------------------------------------------------------------
    // Legal transitions — must return true
    // -------------------------------------------------------------------------

    @ParameterizedTest(name = "{0} -> {1} should be LEGAL")
    @CsvSource({
            // CREATED
            "CREATED,           RUNNING",
            // RUNNING
            "RUNNING,           IN_DOUBT",
            "RUNNING,           VERIFIED_SUCCESS",
            "RUNNING,           VERIFIED_FAILURE",
            // IN_DOUBT
            "IN_DOUBT,          VERIFIED_SUCCESS",
            "IN_DOUBT,          VERIFIED_FAILURE",
            "IN_DOUBT,          RECOVERY_REQUIRED",
            "IN_DOUBT,          MANUAL_ESCALATION",
            // RECOVERY_REQUIRED
            "RECOVERY_REQUIRED, VERIFIED_SUCCESS",
            "RECOVERY_REQUIRED, VERIFIED_FAILURE",
            // VERIFIED_SUCCESS
            "VERIFIED_SUCCESS,  COMPLETED",
            // VERIFIED_FAILURE
            "VERIFIED_FAILURE,  COMPENSATED"
    })
    @DisplayName("Legal transitions")
    void legalTransitions(String from, String to) {
        TransactionState fromState = TransactionState.valueOf(from.trim());
        TransactionState toState   = TransactionState.valueOf(to.trim());
        assertTrue(
                StateTransitionValidator.isLegal(fromState, toState),
                fromState + " -> " + toState + " must be legal");
    }

    // -------------------------------------------------------------------------
    // Illegal transitions — must return false
    // -------------------------------------------------------------------------

    @ParameterizedTest(name = "{0} -> {1} should be ILLEGAL")
    @CsvSource({
            // terminal states must not allow any outgoing transition
            "COMPLETED,          RUNNING",
            "COMPLETED,          IN_DOUBT",
            "COMPENSATED,        RUNNING",
            "COMPENSATED,        VERIFIED_FAILURE",
            // direct skip from CREATED to VERIFIED_SUCCESS (missing RUNNING step)
            "CREATED,            VERIFIED_SUCCESS",
            // backward / arbitrary illegal hops
            "RUNNING,            CREATED",
            "VERIFIED_SUCCESS,   RUNNING",
            "RECOVERY_REQUIRED,  MANUAL_ESCALATION",
            "IN_DOUBT,           COMPLETED",
            "VERIFIED_FAILURE,   COMPLETED"
    })
    @DisplayName("Illegal transitions")
    void illegalTransitions(String from, String to) {
        TransactionState fromState = TransactionState.valueOf(from.trim());
        TransactionState toState   = TransactionState.valueOf(to.trim());
        assertFalse(
                StateTransitionValidator.isLegal(fromState, toState),
                fromState + " -> " + toState + " must be illegal");
    }
}
