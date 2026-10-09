---
phase: 9
plan: 1
wave: 1
depends_on: []
files_modified:
  - taef-server/src/main/java/com/taef/server/engine/AutonomousRecoveryPipeline.java
  - taef-server/src/test/java/com/taef/server/engine/AutonomousRecoveryPipelineTest.java
autonomous: true
user_setup: []
must_haves:
  truths:
    - "AutonomousRecoveryPipeline orchestrates the recovery stages: evidence collection, recovery decision execution, and resource reconciliation"
    - "processTransaction is explicitly non-transactional so database transactions and locks are not held open during external evidence collection"
    - "Reconciliation is invoked automatically when recovery execution yields VERIFIED_SUCCESS or VERIFIED_FAILURE"
    - "When decision is WAIT or MANUAL_ESCALATION, resource reconciliation is not invoked"
    - "Exceptions during candidate processing are caught, logged, and reported cleanly in RecoveryPipelineResult"
  artifacts:
    - "taef-server/src/main/java/com/taef/server/engine/AutonomousRecoveryPipeline.java"
    - "taef-server/src/test/java/com/taef/server/engine/AutonomousRecoveryPipelineTest.java"
---

# Plan 9.1: Autonomous Recovery Pipeline Service

<objective>
Implement `AutonomousRecoveryPipeline` in `taef-server`, orchestrating the full end-to-end recovery sequence for a single transaction (Collect Evidence -> Execute Decision -> Reconcile Resources) with proper non-transactional outer boundaries and comprehensive unit tests.

Purpose: Decouple the sequential execution logic of transaction recovery from background worker scheduling, allowing both autonomous workers and on-demand triggers to execute the pipeline safely.
Output: `AutonomousRecoveryPipeline.java` and `AutonomousRecoveryPipelineTest.java`.
</objective>

<context>
Load for context:
- .gsd/SPEC.md
- .gsd/DECISIONS.md
- taef-server/src/main/java/com/taef/server/engine/RecoveryExecutionService.java
- taef-server/src/main/java/com/taef/server/engine/ResourceReconciliationService.java
- taef-core/src/main/java/com/taef/core/engine/EvidenceCollector.java
</context>

<tasks>

<task type="auto">
  <name>Create AutonomousRecoveryPipeline service</name>
  <files>
    taef-server/src/main/java/com/taef/server/engine/AutonomousRecoveryPipeline.java
  </files>
  <action>
    1. Create `AutonomousRecoveryPipeline.java` in package `com.taef.server.engine`:
       - Define `public record RecoveryPipelineResult(String transactionId, TransactionState stateBefore, TransactionState stateAfter, RecoveryDecisionType decisionType, RecoveryExecutionStatus executionStatus, ReconciliationStatus reconciliationStatus, boolean success, String message)`
       - Inject `EvidenceCollector`, `RecoveryExecutionService`, `ResourceReconciliationService`, and `TransactionRepository`.
       - Method `public RecoveryPipelineResult processTransaction(String transactionId)`:
         - CRITICAL: Do NOT annotate `processTransaction` with `@Transactional`. This ensures no DB connection/transaction is held open while `evidenceCollector.collect()` makes external/network calls.
         - Validate `transactionId` not null and exists in `TransactionRepository`. If not found, return failure result.
         - Read initial `stateBefore` from `TransactionRepository`.
         - Step 1: Collect fresh evidence: `evidenceCollector.collect(transactionId)`.
         - Step 2: Execute recovery: `RecoveryExecutionResult execResult = recoveryExecutionService.executeRecovery(transactionId)`.
           - Inspect `execResult.getStateAfter()`.
         - Step 3: Reconcile resources when applicable:
           - If `execResult.getStateAfter() == TransactionState.VERIFIED_SUCCESS` or `TransactionState.VERIFIED_FAILURE`:
             - Call `resourceReconciliationService.reconcile(transactionId)`.
             - If `VERIFIED_SUCCESS`, reconciliation moves transaction to `COMPLETED`.
             - If `VERIFIED_FAILURE`, reconciliation moves transaction to `COMPENSATED`.
             - Update `finalState` to the post-reconciliation state (`COMPLETED` or `COMPENSATED`).
           - If `execResult.getStatus() == RecoveryExecutionStatus.WAITING`:
             - No reconciliation. `finalState` remains `IN_DOUBT`.
           - If `execResult.getStateAfter() == TransactionState.MANUAL_ESCALATION`:
             - No reconciliation. `finalState` is `MANUAL_ESCALATION`.
         - Return `RecoveryPipelineResult` reflecting all outcome stages.
         - Wrap the execution in try-catch to ensure any unhandled unexpected exception is caught, logged with transaction ID, and returned as a non-successful result with error message without falsely marking terminal state.
  </action>
  <verify>
    .\gradlew.bat :taef-server:compileJava
  </verify>
  <done>
    `AutonomousRecoveryPipeline` compiles cleanly with non-transactional orchestration and granular error handling.
  </done>
</task>

<task type="auto">
  <name>Create AutonomousRecoveryPipelineTest unit tests</name>
  <files>
    taef-server/src/test/java/com/taef/server/engine/AutonomousRecoveryPipelineTest.java
  </files>
  <action>
    1. Create `AutonomousRecoveryPipelineTest.java` in package `com.taef.server.engine`:
       - Use Mockito to mock `EvidenceCollector`, `RecoveryExecutionService`, `ResourceReconciliationService`, and `TransactionRepository`.
       - Test cases:
         - `processTransaction_SuccessFlow_ReconcilesToCompleted`: `executeRecovery` yields `VERIFIED_SUCCESS`, `reconcile` yields `RECONCILED` with `COMPLETED`. Result has `finalState = COMPLETED`, `success = true`.
         - `processTransaction_FailureFlow_ReconcilesToCompensated`: `executeRecovery` yields `VERIFIED_FAILURE`, `reconcile` yields `RECONCILED` with `COMPENSATED`. Result has `finalState = COMPENSATED`, `success = true`.
         - `processTransaction_WaitDecision_DoesNotReconcile`: `executeRecovery` yields `WAIT` / `WAITING`. `reconcile` is never called. Result has `finalState = IN_DOUBT`.
         - `processTransaction_ManualEscalation_DoesNotReconcile`: `executeRecovery` yields `MANUAL_ESCALATION`. `reconcile` is never called. Result has `finalState = MANUAL_ESCALATION`.
         - `processTransaction_UnexpectedException_ReturnsFailureResult`: `evidenceCollector.collect` throws RuntimeException. Caught and returned with `success = false`, error message populated, no false terminal state.
  </action>
  <verify>
    .\gradlew.bat :taef-server:test --tests "com.taef.server.engine.AutonomousRecoveryPipelineTest"
  </verify>
  <done>
    All unit test cases pass, verifying all pipeline branches and exception isolation.
  </done>
</task>

</tasks>

<success_criteria>
- [ ] `AutonomousRecoveryPipeline` coordinates evidence collection, execution, and reconciliation without holding an outer DB transaction.
- [ ] Reconciliation is conditionally triggered only for `VERIFIED_SUCCESS` and `VERIFIED_FAILURE`.
- [ ] All 5 unit test cases in `AutonomousRecoveryPipelineTest` pass with zero regressions.
</success_criteria>
