---
phase: 8
plan: 4
wave: 3
depends_on:
  - "8-03"
files_modified:
  - taef-server/src/test/java/com/taef/server/engine/StuckTransactionDetectorIT.java
autonomous: true
user_setup: []
must_haves:
  truths:
    - "StuckTransactionDetectorIT verifies stuck detection finds strictly eligible IN_DOUBT transactions past the age threshold"
    - "Transactions in non-IN_DOUBT states or scheduled for future retry are strictly excluded"
    - "claimAndScheduleRetry atomically increments retry_count and sets next_retry_at with backoff"
    - "Two concurrent callers attempting to claim the same stuck transaction result in exactly one winner and one loser"
    - "Exhausted retries trigger automatic transition to MANUAL_ESCALATION with reason 'Retry budget exhausted'"
    - "Full test suite passes with zero regressions against historical baseline"
  artifacts:
    - "taef-server/src/test/java/com/taef/server/engine/StuckTransactionDetectorIT.java"
---

# Plan 8.4: Stuck Transaction Detection & Concurrency Integration Tests

<objective>
Implement comprehensive integration tests in `taef-server` using Testcontainers PostgreSQL to validate stuck transaction detection, state exclusion filters, deterministic backoff scheduling, multi-threaded atomic claim exclusivity, and automatic escalation upon retry exhaustion.

Purpose: Provide empirical proof that stuck transaction detection and retry management satisfy all requirements, handle concurrency races without double-claiming, and maintain the existing test baseline.
Output: `StuckTransactionDetectorIT.java` and verified green test suite across all modules.
</objective>

<context>
Load for context:
- .gsd/SPEC.md
- .gsd/DECISIONS.md
- taef-server/src/main/java/com/taef/server/engine/StuckTransactionDetector.java
- taef-server/src/test/java/com/taef/server/resource/ResourceManagerImplIT.java
</context>

<tasks>

<task type="auto">
  <name>Create StuckTransactionDetectorIT integration test suite</name>
  <files>
    taef-server/src/test/java/com/taef/server/engine/StuckTransactionDetectorIT.java
  </files>
  <action>
    Create `StuckTransactionDetectorIT.java` with `@SpringBootTest`, `@Testcontainers`, and PostgreSQL container:
    1. Test Stuck Detection Eligibility:
       - Seed an `IN_DOUBT` transaction with `updated_at` backdated 60 seconds (older than 30s threshold) and `next_retry_at = null`.
       - Seed a recent `IN_DOUBT` transaction with `updated_at = now`.
       - Seed a future-scheduled `IN_DOUBT` transaction with `next_retry_at = now + 60s`.
       - Seed transactions in `RUNNING`, `RECOVERY_REQUIRED`, `COMPLETED`, `COMPENSATED`.
       - Call `stuckTransactionDetector.detectStuckTransactions()`.
       - Verify: Only the backdated eligible `IN_DOUBT` transaction is returned.
    2. Test Atomic Claim & Backoff Scheduling:
       - Seed an eligible stuck transaction (`retry_count = 0`).
       - Call `boolean claimed = stuckTransactionDetector.claimAndScheduleRetry(txId)`.
       - Verify: `claimed` is true. `retry_count` is 1. `next_retry_at` is set in the future (~2s).
       - Verify subsequent call to `detectStuckTransactions()` no longer returns this transaction.
    3. Test Concurrent Claim Exclusivity:
       - Seed an eligible stuck transaction.
       - Spin up 2 concurrent threads racing to call `claimAndScheduleRetry(txId)` with a `CountDownLatch`.
       - Verify: Exactly 1 thread succeeds (returns true), and 1 thread fails (returns false).
       - Verify `retry_count` is 1 in the database (no double increment).
    4. Test Automatic Escalation on Retry Exhaustion:
       - Seed an `IN_DOUBT` transaction with `retry_count = 3` (exhausted).
       - Call `stuckTransactionDetector.escalateExhaustedTransactions()`.
       - Verify: Transaction transitions to `MANUAL_ESCALATION`.
       - Verify: Transaction event is logged with reason `"Retry budget exhausted"`.
  </action>
  <verify>.\gradlew.bat :taef-server:test --tests "com.taef.server.engine.StuckTransactionDetectorIT"</verify>
  <done>All StuckTransactionDetector integration tests pass.</done>
</task>

<task type="auto">
  <name>Run full clean test suite across all modules</name>
  <files>taef-server/src/test/java/com/taef/server/engine/StuckTransactionDetectorIT.java</files>
  <action>
    Execute full project verification:
    `.\gradlew.bat clean test`
    Confirm:
    - 0 compilation errors.
    - 0 test failures or errors.
    - Test count increases beyond 150 baseline.
  </action>
  <verify>.\gradlew.bat clean test</verify>
  <done>Entire test suite passes cleanly with zero regressions.</done>
</task>

</tasks>

<verification>
After all tasks, verify:
- [ ] Stuck transaction detection correctly isolates eligible `IN_DOUBT` candidates
- [ ] Safe atomic claiming prevents duplicate claims under concurrent execution
- [ ] Retry exhaustion automatically escalates to `MANUAL_ESCALATION` with proper event auditing
- [ ] `.\gradlew.bat clean test` passes with zero failures across all modules
</verification>

<success_criteria>
- [ ] All integration tests pass
- [ ] Total test count increases with new Phase 8 tests
- [ ] Zero regressions against 150-test baseline
</success_criteria>
