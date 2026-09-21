package com.taef.core.engine;

import com.taef.core.model.RecoveryDecision;
import com.taef.core.model.RecoveryExecutionResult;

/**
 * Framework-independent contract for orchestrating recovery decisions and applying
 * legal state transitions through the {@link TransactionCoordinator}.
 */
public interface RecoveryOrchestrator {

    /**
     * Executes the supplied {@link RecoveryDecision} for the specified transaction,
     * verifying transition legality and enforcing idempotency.
     *
     * @param transactionId the unique transaction identifier (must not be null)
     * @param decision      the recovery decision recommendation (must not be null)
     * @param coordinator   the transaction coordinator managing lifecycle transitions (must not be null)
     * @return the execution result detailing the outcome
     */
    RecoveryExecutionResult execute(
            String transactionId,
            RecoveryDecision decision,
            TransactionCoordinator coordinator
    );
}
