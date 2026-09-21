package com.taef.core.engine;

import com.taef.core.model.RecoveryDecision;
import com.taef.core.model.RecoveryDecisionType;
import com.taef.core.model.RecoveryExecutionResult;
import com.taef.core.model.RecoveryExecutionStatus;
import com.taef.core.model.ReportedState;
import com.taef.core.model.TransactionState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StandardRecoveryOrchestratorTest {

    private StandardRecoveryOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        orchestrator = new StandardRecoveryOrchestrator();
    }

    @Test
    @DisplayName("1. VERIFY_SUCCESS from IN_DOUBT transitions to VERIFIED_SUCCESS")
    void testVerifySuccess_fromInDoubt() {
        StubCoordinator coordinator = new StubCoordinator(TransactionState.IN_DOUBT);
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.VERIFY_SUCCESS,
                ReportedState.SUCCESS,
                0.95,
                0.85,
                "SUCCESS confidence 0.95 >= high threshold 0.85",
                false
        );

        RecoveryExecutionResult result = orchestrator.execute("tx-1", decision, coordinator);

        assertNotNull(result);
        assertEquals(RecoveryExecutionStatus.APPLIED, result.getStatus());
        assertTrue(result.isApplied());
        assertFalse(result.isIdempotent());
        assertEquals(TransactionState.IN_DOUBT, result.getStateBefore());
        assertEquals(TransactionState.VERIFIED_SUCCESS, result.getStateAfter());
        assertEquals(TransactionState.VERIFIED_SUCCESS, coordinator.getState("tx-1"));
        assertEquals(1, coordinator.getTransitionCount());
    }

    @Test
    @DisplayName("2. VERIFY_FAILURE from IN_DOUBT transitions to VERIFIED_FAILURE")
    void testVerifyFailure_fromInDoubt() {
        StubCoordinator coordinator = new StubCoordinator(TransactionState.IN_DOUBT);
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.VERIFY_FAILURE,
                ReportedState.FAILED,
                0.92,
                0.85,
                "FAILED confidence 0.92 >= high threshold 0.85",
                false
        );

        RecoveryExecutionResult result = orchestrator.execute("tx-1", decision, coordinator);

        assertNotNull(result);
        assertEquals(RecoveryExecutionStatus.APPLIED, result.getStatus());
        assertTrue(result.isApplied());
        assertEquals(TransactionState.IN_DOUBT, result.getStateBefore());
        assertEquals(TransactionState.VERIFIED_FAILURE, result.getStateAfter());
        assertEquals(TransactionState.VERIFIED_FAILURE, coordinator.getState("tx-1"));
        assertEquals(1, coordinator.getTransitionCount());
    }

    @Test
    @DisplayName("3. MANUAL_ESCALATION from IN_DOUBT transitions to MANUAL_ESCALATION")
    void testManualEscalation_fromInDoubt() {
        StubCoordinator coordinator = new StubCoordinator(TransactionState.IN_DOUBT);
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.MANUAL_ESCALATION,
                ReportedState.UNKNOWN,
                0.90,
                0.85,
                "UNKNOWN confidence 0.90 >= high threshold 0.85; outcome indeterminate",
                false
        );

        RecoveryExecutionResult result = orchestrator.execute("tx-1", decision, coordinator);

        assertNotNull(result);
        assertEquals(RecoveryExecutionStatus.APPLIED, result.getStatus());
        assertTrue(result.isApplied());
        assertEquals(TransactionState.IN_DOUBT, result.getStateBefore());
        assertEquals(TransactionState.MANUAL_ESCALATION, result.getStateAfter());
        assertEquals(TransactionState.MANUAL_ESCALATION, coordinator.getState("tx-1"));
        assertEquals(1, coordinator.getTransitionCount());
    }

    @Test
    @DisplayName("4. WAIT decision yields WAITING status and leaves transaction state unchanged")
    void testWaitDecision_leavesStateUnchanged() {
        StubCoordinator coordinator = new StubCoordinator(TransactionState.IN_DOUBT);
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.WAIT,
                ReportedState.SUCCESS,
                0.72,
                0.85,
                "SUCCESS confidence 0.72 between thresholds",
                true
        );

        RecoveryExecutionResult result = orchestrator.execute("tx-1", decision, coordinator);

        assertNotNull(result);
        assertEquals(RecoveryExecutionStatus.WAITING, result.getStatus());
        assertTrue(result.isWaiting());
        assertFalse(result.isApplied());
        assertEquals(TransactionState.IN_DOUBT, result.getStateBefore());
        assertEquals(TransactionState.IN_DOUBT, result.getStateAfter());
        assertEquals(TransactionState.IN_DOUBT, coordinator.getState("tx-1"));
        assertEquals(0, coordinator.getTransitionCount());
    }

    @Test
    @DisplayName("5. Repeated VERIFY_SUCCESS when already in VERIFIED_SUCCESS yields ALREADY_APPLIED")
    void testVerifySuccess_whenAlreadyVerifiedSuccess_isIdempotent() {
        StubCoordinator coordinator = new StubCoordinator(TransactionState.VERIFIED_SUCCESS);
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.VERIFY_SUCCESS,
                ReportedState.SUCCESS,
                0.95,
                0.85,
                "SUCCESS confidence 0.95 >= high threshold 0.85",
                false
        );

        RecoveryExecutionResult result = orchestrator.execute("tx-1", decision, coordinator);

        assertNotNull(result);
        assertEquals(RecoveryExecutionStatus.ALREADY_APPLIED, result.getStatus());
        assertTrue(result.isIdempotent());
        assertFalse(result.isApplied());
        assertEquals(TransactionState.VERIFIED_SUCCESS, result.getStateBefore());
        assertEquals(TransactionState.VERIFIED_SUCCESS, result.getStateAfter());
        assertEquals(0, coordinator.getTransitionCount());
    }

    @Test
    @DisplayName("6. Repeated VERIFY_FAILURE when already in VERIFIED_FAILURE yields ALREADY_APPLIED")
    void testVerifyFailure_whenAlreadyVerifiedFailure_isIdempotent() {
        StubCoordinator coordinator = new StubCoordinator(TransactionState.VERIFIED_FAILURE);
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.VERIFY_FAILURE,
                ReportedState.FAILED,
                0.92,
                0.85,
                "FAILED confidence 0.92 >= high threshold 0.85",
                false
        );

        RecoveryExecutionResult result = orchestrator.execute("tx-1", decision, coordinator);

        assertNotNull(result);
        assertEquals(RecoveryExecutionStatus.ALREADY_APPLIED, result.getStatus());
        assertTrue(result.isIdempotent());
        assertEquals(TransactionState.VERIFIED_FAILURE, result.getStateBefore());
        assertEquals(TransactionState.VERIFIED_FAILURE, result.getStateAfter());
        assertEquals(0, coordinator.getTransitionCount());
    }

    @Test
    @DisplayName("7. Repeated MANUAL_ESCALATION when already in MANUAL_ESCALATION yields ALREADY_APPLIED")
    void testManualEscalation_whenAlreadyManualEscalation_isIdempotent() {
        StubCoordinator coordinator = new StubCoordinator(TransactionState.MANUAL_ESCALATION);
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.MANUAL_ESCALATION,
                ReportedState.UNKNOWN,
                0.40,
                0.50,
                "UNKNOWN confidence 0.40 below low threshold 0.50",
                false
        );

        RecoveryExecutionResult result = orchestrator.execute("tx-1", decision, coordinator);

        assertNotNull(result);
        assertEquals(RecoveryExecutionStatus.ALREADY_APPLIED, result.getStatus());
        assertTrue(result.isIdempotent());
        assertEquals(TransactionState.MANUAL_ESCALATION, result.getStateBefore());
        assertEquals(TransactionState.MANUAL_ESCALATION, result.getStateAfter());
        assertEquals(0, coordinator.getTransitionCount());
    }

    @Test
    @DisplayName("8. Illegal transition from CREATED to VERIFIED_SUCCESS is REJECTED")
    void testIllegalTransition_fromCreated_returnsRejected() {
        StubCoordinator coordinator = new StubCoordinator(TransactionState.CREATED);
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.VERIFY_SUCCESS,
                ReportedState.SUCCESS,
                0.95,
                0.85,
                "SUCCESS confidence 0.95",
                false
        );

        RecoveryExecutionResult result = orchestrator.execute("tx-1", decision, coordinator);

        assertNotNull(result);
        assertEquals(RecoveryExecutionStatus.REJECTED, result.getStatus());
        assertTrue(result.isRejected());
        assertFalse(result.isApplied());
        assertEquals(TransactionState.CREATED, result.getStateBefore());
        assertEquals(TransactionState.CREATED, result.getStateAfter());
        assertEquals(0, coordinator.getTransitionCount());
        assertTrue(result.getReason().contains("Illegal transition"));
    }

    @Test
    @DisplayName("9. Illegal transition from COMPLETED to VERIFIED_SUCCESS is REJECTED")
    void testIllegalTransition_fromCompleted_returnsRejected() {
        StubCoordinator coordinator = new StubCoordinator(TransactionState.COMPLETED);
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.VERIFY_SUCCESS,
                ReportedState.SUCCESS,
                0.95,
                0.85,
                "SUCCESS confidence 0.95",
                false
        );

        RecoveryExecutionResult result = orchestrator.execute("tx-1", decision, coordinator);

        assertNotNull(result);
        assertEquals(RecoveryExecutionStatus.REJECTED, result.getStatus());
        assertTrue(result.isRejected());
        assertEquals(TransactionState.COMPLETED, coordinator.getState("tx-1"));
        assertEquals(0, coordinator.getTransitionCount());
    }

    @Test
    @DisplayName("10. Illegal transition from RUNNING to MANUAL_ESCALATION is REJECTED")
    void testIllegalTransition_fromRunningToManualEscalation_returnsRejected() {
        StubCoordinator coordinator = new StubCoordinator(TransactionState.RUNNING);
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.MANUAL_ESCALATION,
                ReportedState.UNKNOWN,
                0.40,
                0.50,
                "UNKNOWN confidence 0.40",
                false
        );

        RecoveryExecutionResult result = orchestrator.execute("tx-1", decision, coordinator);

        assertNotNull(result);
        assertEquals(RecoveryExecutionStatus.REJECTED, result.getStatus());
        assertTrue(result.isRejected());
        assertEquals(TransactionState.RUNNING, coordinator.getState("tx-1"));
        assertEquals(0, coordinator.getTransitionCount());
    }

    @Test
    @DisplayName("11. Null arguments throw NullPointerException")
    void testNullArguments_throwNullPointerException() {
        StubCoordinator coordinator = new StubCoordinator(TransactionState.IN_DOUBT);
        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.VERIFY_SUCCESS,
                ReportedState.SUCCESS,
                0.95,
                0.85,
                "reason",
                false
        );

        assertThrows(NullPointerException.class, () -> orchestrator.execute(null, decision, coordinator));
        assertThrows(NullPointerException.class, () -> orchestrator.execute("tx-1", null, coordinator));
        assertThrows(NullPointerException.class, () -> orchestrator.execute("tx-1", decision, null));
    }

    @Test
    @DisplayName("12. Coordinator exception during transition is safely caught as REJECTED")
    void testCoordinatorException_handledSafely() {
        TransactionCoordinator failingCoordinator = new TransactionCoordinator() {
            @Override
            public String createTransaction(String orderId, List<String> resourceIds) { return "tx-1"; }
            @Override
            public void transitionTo(String transactionId, TransactionState newState, String reason) {
                throw new RuntimeException("Database timeout during commit");
            }
            @Override
            public TransactionState getState(String transactionId) { return TransactionState.IN_DOUBT; }
        };

        RecoveryDecision decision = new RecoveryDecision(
                RecoveryDecisionType.VERIFY_SUCCESS,
                ReportedState.SUCCESS,
                0.95,
                0.85,
                "reason",
                false
        );

        RecoveryExecutionResult result = orchestrator.execute("tx-1", decision, failingCoordinator);

        assertNotNull(result);
        assertEquals(RecoveryExecutionStatus.REJECTED, result.getStatus());
        assertTrue(result.isRejected());
        assertTrue(result.getReason().contains("Execution failed"));
    }

    static class StubCoordinator implements TransactionCoordinator {
        private TransactionState state;
        private int transitionCount = 0;

        StubCoordinator(TransactionState initialState) {
            this.state = initialState;
        }

        @Override
        public String createTransaction(String orderId, List<String> resourceIds) {
            return "tx-stub";
        }

        @Override
        public void transitionTo(String transactionId, TransactionState newState, String reason) {
            if (!StateTransitionValidator.isLegal(state, newState)) {
                throw new IllegalStateException("Illegal transition from " + state + " to " + newState);
            }
            this.state = newState;
            this.transitionCount++;
        }

        @Override
        public TransactionState getState(String transactionId) {
            return state;
        }

        public int getTransitionCount() {
            return transitionCount;
        }
    }
}
