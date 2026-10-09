---
phase: 9
plan: 2
wave: 2
depends_on:
  - 9-01
files_modified:
  - taef-server/src/main/resources/application.yml
  - taef-server/src/main/java/com/taef/server/engine/RecoveryWorker.java
  - taef-server/src/test/java/com/taef/server/engine/RecoveryWorkerTest.java
autonomous: true
user_setup: []
must_haves:
  truths:
    - "RecoveryWorker executes periodic recovery sweeps via @Scheduled with configurable interval"
    - "RecoveryWorker is disabled by default in test/base configuration (taef.recovery.worker.enabled=false)"
    - "runRecoveryCycle provides a public synchronous execution method for deterministic testing"
    - "Batch size is strictly capped at taef.recovery.worker.batch-size (default 10) to avoid claiming unprocessed candidates"
    - "Housekeeping tasks (reclaiming expired leases and escalating exhausted transactions) run on every cycle with isolated exception handling"
    - "Per-transaction exception isolation ensures a failure on one candidate never prevents processing of remaining candidates"
  artifacts:
    - "taef-server/src/main/resources/application.yml"
    - "taef-server/src/main/java/com/taef/server/engine/RecoveryWorker.java"
    - "taef-server/src/test/java/com/taef/server/engine/RecoveryWorkerTest.java"
---

# Plan 9.2: Background Recovery Worker & Scheduling Configuration

<objective>
Implement `RecoveryWorker` in `taef-server`, providing non-blocking scheduled polling, batch-size enforcement, atomic candidate claiming, dual housekeeping (lease reclamation and retry exhaustion escalation), and robust per-candidate exception isolation.

Purpose: Deliver the operational background execution engine required by REQ-05 and REQ-06 while preserving complete determinism and safety in test environments.
Output: `application.yml` updates, `RecoveryWorker.java`, and unit test suite `RecoveryWorkerTest.java`.
</objective>

<context>
Load for context:
- .gsd/SPEC.md
- .gsd/DECISIONS.md
- taef-server/src/main/java/com/taef/server/engine/StuckTransactionDetector.java
- taef-server/src/main/java/com/taef/server/engine/AutonomousRecoveryPipeline.java
- taef-core/src/main/java/com/taef/core/engine/ResourceManager.java
</context>

<tasks>

<task type="auto">
  <name>Configure worker properties in application.yml and implement RecoveryWorker</name>
  <files>
    taef-server/src/main/resources/application.yml
    taef-server/src/main/java/com/taef/server/engine/RecoveryWorker.java
  </files>
  <action>
    1. In `taef-server/src/main/resources/application.yml`:
       - Add configuration under `taef.recovery.worker`:
         - `enabled: false` (disabled by default in test/base environment)
         - `interval: 5s`
         - `batch-size: 10`
    2. In `taef-server/src/main/java/com/taef/server/engine/RecoveryWorker.java`:
       - Annotate with `@Component` (or `@Service`).
       - Inject:
         - `StuckTransactionDetector stuckTransactionDetector`
         - `AutonomousRecoveryPipeline autonomousRecoveryPipeline`
         - `ResourceManager resourceManager`
         - `@Value("${taef.recovery.worker.enabled:false}") boolean enabled`
         - `@Value("${taef.recovery.worker.batch-size:10}") int batchSize`
       - Define return record:
         `public record RecoveryCycleResult(int candidatesDetected, int candidatesClaimed, int candidatesProcessed, int reclaimedLeases, int escalatedTransactions)`
       - Add scheduled method:
         ```java
         @Scheduled(fixedDelayString = "${taef.recovery.worker.interval:5s}")
         public void scheduledSweep() {
             if (!enabled) {
                 return;
             }
             runRecoveryCycle();
         }
         ```
       - Add public synchronous method:
         `public RecoveryCycleResult runRecoveryCycle()`:
         - **Step 1: Housekeeping — Expired Leases**:
           Wrap in try-catch: `int reclaimedLeases = resourceManager.reclaimExpired();` Log summary or catch error without aborting.
         - **Step 2: Housekeeping — Retry Exhaustion Escalation**:
           Wrap in try-catch: `int escalatedTransactions = stuckTransactionDetector.escalateExhaustedTransactions();` Log summary or catch error without aborting.
         - **Step 3: Candidate Discovery & Bounded Batching**:
           `List<UUID> stuckIds = stuckTransactionDetector.detectStuckTransactions();`
           Bound candidates to `batchSize`: `List<UUID> batch = stuckIds.stream().limit(batchSize).toList();`
         - **Step 4: Atomic Claiming & Pipeline Invocation**:
           For each candidate in `batch`:
             - Try:
               - Atomically claim candidate: `boolean claimed = stuckTransactionDetector.claimAndScheduleRetry(txId);`
               - If claimed:
                 - increment `claimedCount`.
                 - `autonomousRecoveryPipeline.processTransaction(txId.toString());`
                 - increment `processedCount`.
               - Else:
                 - Candidate was raced by another worker or changed state; skip safely.
             - Catch (Exception e):
               - Log ERROR detailing `txId`, processing stage, and error message.
               - DO NOT rethrow; continue loop to isolate candidate failures.
         - Return `RecoveryCycleResult` containing exact counts.
  </action>
  <verify>
    .\gradlew.bat :taef-server:compileJava
  </verify>
  <done>
    `application.yml` and `RecoveryWorker` compile cleanly with isolated housekeeping and bounded candidate claiming.
  </done>
</task>

<task type="auto">
  <name>Create RecoveryWorkerTest unit tests</name>
  <files>
    taef-server/src/test/java/com/taef/server/engine/RecoveryWorkerTest.java
  </files>
  <action>
    1. Create `RecoveryWorkerTest.java` in package `com.taef.server.engine`:
       - Use Mockito to mock `StuckTransactionDetector`, `AutonomousRecoveryPipeline`, and `ResourceManager`.
       - Test cases:
         - `runRecoveryCycle_enforcesBatchSizeLimit`: mock detector returning 15 stuck UUIDs, configure batch size = 10. Verify exactly 10 are claimed and processed.
         - `runRecoveryCycle_isolatesHousekeepingErrors`: mock `resourceManager.reclaimExpired()` throwing RuntimeException. Verify candidate claiming and pipeline execution still succeed.
         - `runRecoveryCycle_isolatesCandidateErrors`: mock candidate 1 throwing RuntimeException during `processTransaction`. Verify candidate 2 is still processed without aborting the cycle.
         - `runRecoveryCycle_skipsUnclaimedCandidates`: mock `claimAndScheduleRetry` returning false for candidate. Verify `processTransaction` is not called for that candidate.
         - `scheduledSweep_doesNotRunWhenDisabled`: when `enabled = false`, calling `scheduledSweep()` returns immediately without invoking detector or pipeline.
  </action>
  <verify>
    .\gradlew.bat :taef-server:test --tests "com.taef.server.engine.RecoveryWorkerTest"
  </verify>
  <done>
    All unit test cases pass, verifying batch sizing, error isolation, claiming exclusivity, and scheduled gating.
  </done>
</task>

</tasks>

<success_criteria>
- [ ] `RecoveryWorker` supports both scheduled sweeps and synchronous on-demand execution.
- [ ] Batch size cap prevents claiming more candidates than can be processed in a cycle.
- [ ] Housekeeping and candidate failures are strictly isolated.
- [ ] All unit test cases in `RecoveryWorkerTest` pass cleanly.
</success_criteria>
