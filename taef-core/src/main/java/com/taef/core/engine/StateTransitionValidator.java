package com.taef.core.engine;

import com.taef.core.model.TransactionState;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Validates whether a state transition between two {@link TransactionState} values
 * is permitted according to the TAEF protocol state machine.
 *
 * <p>Legal transitions:
 * <pre>
 * CREATED            -> RUNNING
 * RUNNING            -> IN_DOUBT, VERIFIED_SUCCESS, VERIFIED_FAILURE
 * IN_DOUBT           -> VERIFIED_SUCCESS, VERIFIED_FAILURE, RECOVERY_REQUIRED, MANUAL_ESCALATION
 * RECOVERY_REQUIRED  -> VERIFIED_SUCCESS, VERIFIED_FAILURE
 * VERIFIED_SUCCESS   -> COMPLETED, MANUAL_ESCALATION
 * VERIFIED_FAILURE   -> COMPENSATED, MANUAL_ESCALATION
 * </pre>
 *
 * <p>COMPLETED and COMPENSATED are terminal states — no transitions are allowed out of them.
 */
public final class StateTransitionValidator {

    private static final Map<TransactionState, Set<TransactionState>> LEGAL_TRANSITIONS =
            Map.of(
                    TransactionState.CREATED,
                    EnumSet.of(TransactionState.RUNNING),

                    TransactionState.RUNNING,
                    EnumSet.of(
                            TransactionState.IN_DOUBT,
                            TransactionState.VERIFIED_SUCCESS,
                            TransactionState.VERIFIED_FAILURE),

                    TransactionState.IN_DOUBT,
                    EnumSet.of(
                            TransactionState.VERIFIED_SUCCESS,
                            TransactionState.VERIFIED_FAILURE,
                            TransactionState.RECOVERY_REQUIRED,
                            TransactionState.MANUAL_ESCALATION),

                    TransactionState.RECOVERY_REQUIRED,
                    EnumSet.of(
                            TransactionState.VERIFIED_SUCCESS,
                            TransactionState.VERIFIED_FAILURE),

                    TransactionState.VERIFIED_SUCCESS,
                    EnumSet.of(TransactionState.COMPLETED, TransactionState.MANUAL_ESCALATION),

                    TransactionState.VERIFIED_FAILURE,
                    EnumSet.of(TransactionState.COMPENSATED, TransactionState.MANUAL_ESCALATION)
            );

    private StateTransitionValidator() {
        // utility class — not instantiable
    }

    /**
     * Returns {@code true} if and only if the transition from {@code from} to {@code to}
     * is a legal state transition according to the TAEF protocol state machine.
     *
     * <p>Transitions out of terminal states ({@code COMPLETED}, {@code COMPENSATED}) always
     * return {@code false}.
     *
     * @param from the current state
     * @param to   the proposed next state
     * @return {@code true} if the transition is legal, {@code false} otherwise
     */
    public static boolean isLegal(TransactionState from, TransactionState to) {
        Set<TransactionState> allowed = LEGAL_TRANSITIONS.get(from);
        if (allowed == null) {
            return false;
        }
        return allowed.contains(to);
    }
}
