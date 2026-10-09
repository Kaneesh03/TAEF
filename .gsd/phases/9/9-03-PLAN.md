---
phase: 9
plan: 3
wave: 3
depends_on:
  - 9-01
  - 9-02
files_modified:
  - taef-server/src/test/java/com/taef/server/engine/RecoveryWorkerIT.java
autonomous: true
user_setup: []
must_haves:
  truths:
    - "Autonomous recovery cycle drives stuck IN_DOUBT transaction with TX_COMMITTED evidence to COMPLETED and commits resource reservations"
    - "Autonomous recovery cycle drives stuck IN_DOUBT transaction with TX_ABORTED evidence to COMPENSATED and releases resource reservations"
    - "Transactions with inconclusive evidence respect exponential backoff, advance retry_count, and escalate to MANUAL_ESCALATION upon exhaustion"
    - "Per-transaction exception isolation ensures failures on one transaction do not prevent successful recovery of other transactions in the batch"
    - "Expired resource reservations are autonomously reclaimed to EXPIRED during the worker housekeeping step"
  artifacts:
    - "taef-server/src/test/java/com/taef/server/engine/RecoveryWorkerIT.java"
---

# Plan 9.3: End-to-End Autonomous Pipeline Integration Tests

<objective>
Implement comprehensive Testcontainers PostgreSQL integration tests in `RecoveryWorkerIT`, verifying end-to-end autonomous recovery cycles without manual HTTP intervention across success, failure/compensation, backoff exhaustion, error isolation, batch sizing, and lease reclamation.

Purpose: Validate REQ-05 and REQ-06 empirically against a real PostgreSQL database with full concurrency, transactions, and event audit verification.
Output: `RecoveryWorkerIT.java`.
</objective>

<context>
Load for context:
- .gsd/SPEC.md
- .gsd/DECISIONS.md
- taef-server/src/main/java/com/taef/server/engine/RecoveryWorker.java
- taef-server/src/main/java/com/taef/server/engine/AutonomousRecoveryPipeline.java
- taef-server/src/test/java/com/taef/server/engine/StuckTransactionDetectorIT.java
- taef-server/src/test/java/com/taef/server/controller/RecoveryExecutionEndpointIT.java
</context>

<tasks>

<task type="auto">
  <name>Create RecoveryWorkerIT Testcontainers integration test suite</name>
  <files>
    taef-server/src/test/java/com/taef/server/engine/RecoveryWorkerIT.java
  </files>
  <action>
    1. Create `RecoveryWorkerIT.java` in `com.taef.server.engine`:
       - Configure `@SpringBootTest`, `@Testcontainers`, dynamic PostgreSQL properties.
       - Autowire `RecoveryWorker`, `TransactionCoordinator`, `TransactionRepository`, `TransactionEventRepository`, `ResourceRepository`, `ResourceReservationRepository`, `EvidenceSourceRegistry`, `EvidenceSourceRepository`, `EvidenceRepository`.
       - Clean up repositories in `@BeforeEach`.
       - Implement test cases:
         1. `autonomousRecovery_successFlow_transitionsToCompletedAndCommitsReservations`:
            - Register evidence source returning `TX_COMMITTED` (high reliability).
            - Create transaction with resource reservation "res-succ-1".
            - Transition `CREATED -> RUNNING -> IN_DOUBT`.
            - Age `updated_at` past 30s.
            - Execute `recoveryWorker.runRecoveryCycle()`.
            - Verify:
              - Transaction `currentState == COMPLETED`.
              - Events contain transitions: `IN_DOUBT -> VERIFIED_SUCCESS` and `VERIFIED_SUCCESS -> COMPLETED`.
              - Reservation status is `COMMITTED`.
              - Resource status is `AVAILABLE`.
         2. `autonomousRecovery_failureFlow_transitionsToCompensatedAndReleasesReservations`:
            - Register evidence source returning `TX_ABORTED`.
            - Create transaction with resource reservation "res-fail-1".
            - Transition to `IN_DOUBT`, age past 30s.
            - Execute `recoveryWorker.runRecoveryCycle()`.
            - Verify:
              - Transaction `currentState == COMPENSATED`.
              - Events contain transitions: `IN_DOUBT -> VERIFIED_FAILURE` and `VERIFIED_FAILURE -> COMPENSATED`.
              - Reservation status is `RELEASED`.
              - Resource status is `AVAILABLE`.
         3. `autonomousRecovery_inconclusiveRetries_advancesBackoffAndEscalatesOnExhaustion`:
            - Create transaction in `IN_DOUBT`, age past 30s. No evidence source registered (decision yields `WAIT` / inconclusive).
            - Cycle 1: `runRecoveryCycle()` claims transaction, `retry_count` becomes 1, `next_retry_at` set in future, state remains `IN_DOUBT`.
            - Simulate time advancement past `next_retry_at`.
            - Cycle 2 & 3: Repeat to advance `retry_count` up to 3 (`maxAttempts`).
            - Cycle 4: Housekeeping runs `escalateExhaustedTransactions()`, transitioning transaction to `MANUAL_ESCALATION` with `"Retry budget exhausted"`.
         4. `autonomousRecovery_perCandidateErrorIsolation_andIdempotency`:
            - Create two stuck transactions: candidate A and candidate B.
            - Candidate A has valid evidence for `TX_COMMITTED`.
            - Candidate B has a mock/faulty source throwing an exception.
            - Execute `recoveryWorker.runRecoveryCycle()`.
            - Verify: Candidate A completes to `COMPLETED`; Candidate B failure is isolated (caught and logged) and candidate B remains in `IN_DOUBT` with backoff scheduled.
            - Re-executing cycle leaves completed Candidate A untouched (idempotent).
         5. `autonomousRecovery_expiredLeaseReclamation_andBatchSizing`:
            - Insert expired resource reservation for an inactive transaction (`expires_at` in past).
            - Execute `recoveryWorker.runRecoveryCycle()`.
            - Verify expired reservation is marked `EXPIRED` and resource reset to `AVAILABLE`.
  </action>
  <verify>
    .\gradlew.bat :taef-server:test --tests "com.taef.server.engine.RecoveryWorkerIT"
  </verify>
  <done>
    All 5 end-to-end integration tests pass, proving autonomous pipeline execution, lease reclamation, error isolation, and exhaustion escalation against PostgreSQL.
  </done>
</task>

</tasks>

<success_criteria>
- [ ] Autonomous success and failure pipelines execute end-to-end without manual intervention.
- [ ] Resource reservations are committed on `COMPLETED` and released on `COMPENSATED`.
- [ ] Inconclusive decisions respect retry backoff and culminate in `MANUAL_ESCALATION` on exhaustion.
- [ ] Error isolation guarantees one failing transaction does not impact other candidates.
- [ ] Expired lease reclamation runs on every cycle.
</success_criteria>
