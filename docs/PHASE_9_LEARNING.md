# TAEF Phase 9 — Background Recovery Worker & Autonomous Pipeline Guide

## 1. Executive Overview & Problem Statement

### 1.1 The Classical Distributed Recovery Dilemma
In distributed systems implementing two-phase commit (2PC) or distributed saga workflows, the coordinator or participants frequently face the **in-doubt window**:
- Phase 1 (`PREPARE`): Participants vote `PREPARED` and place local resources into reservation locks.
- Phase 2 (`COMMIT` / `ROLLBACK`): The coordinator issues the terminal directive. If the coordinator crashes or the network partitions before the directive reaches all participants, transactions remain stranded in `IN_DOUBT`.

Historically, distributed transaction recovery engines addressed this failure state through one of two suboptimal patterns:
1. **Manual Operator Intervention via REST Endpoints:**
   In early development phases of TAEF (Phases 1–6), recovering an in-doubt transaction required an external administrator or script to sequentially invoke discrete HTTP endpoints:
   ```
   POST /transactions/{id}/evidence/collect
   POST /transactions/{id}/evidence/fuse
   POST /transactions/{id}/recovery/decision
   POST /transactions/{id}/recovery/execute
   POST /transactions/{id}/reconciliation
   ```
   This manual pattern fails in production environments: it introduces catastrophic human latency, fails to scale when hundreds of transactions stall during datacenter blips, and leaves resource reservation locks held indefinitely, causing cascading lock contention across unrelated workflows.
2. **Naive Polling Cron Jobs without Boundary Isolation:**
   Traditional recovery crons often wrap an entire batch of stuck transactions into a single database transaction. If one candidate throws a transient RPC error or database constraint violation, the entire batch rolls back, causing retry loops, lock starvation, and denial of service.

### 1.2 Phase 9 Solution: Autonomous Trust-Adaptive Recovery
Phase 9 completes TAEF's transition from an interactive tool to an **autonomous, self-healing recovery engine**:
- **Periodic Autonomous Sweeps:** A background `RecoveryWorker` continuously identifies eligible candidates without external prompts.
- **Dual Housekeeping:** Before candidate processing, every cycle reaps expired resource reservation leases and escalates retry-exhausted transactions to `MANUAL_ESCALATION`.
- **End-to-End Pipeline Orchestration:** A dedicated `AutonomousRecoveryPipeline` coordinates multi-source evidence probing, trust-weighted Dempster-Shafer mathematical fusion, threshold-based decision evaluation, state transitions, and resource reconciliation in a single unified execution.
- **Strict Error & Concurrency Isolation:** Non-transactional pipeline boundaries prevent cascade rollbacks, while atomic optimistic row-level locking ensures safe multi-node worker scaling.

---

## 2. Architecture & Component Responsibilities

The Phase 9 architecture cleanly decouples background scheduling, batch lifecycle management, atomic database claiming, and stage-by-stage recovery orchestration.

```
+-------------------------------------------------------------------------------+
|                                RecoveryWorker                                 |
|  - Scheduled trigger (@Scheduled or runRecoveryCycle())                       |
|  - Housekeeping: Expired lease cleanup & retry exhaustion escalation          |
|  - Batch bounds: taef.recovery.worker.batch-size                              |
|  - Per-candidate error isolation loop                                         |
+-------------------------------------------------------------------------------+
             |                                              |
      (Dual Housekeeping)                            (Claim Candidates)
             |                                              |
             v                                              v
+--------------------------+                 +-------------------------------+
|     ResourceManager      |                 |   StuckTransactionDetector    |
| - reclaimExpired()       |                 | - findStuckInDoubt()          |
| - releases orphaned rows |                 | - claimCandidateForRetry()    |
+--------------------------+                 +-------------------------------+
                                                            |
                                                   (Process Candidate)
                                                            |
                                                            v
+-------------------------------------------------------------------------------+
|                          AutonomousRecoveryPipeline                           |
|  - Non-transactional coordinator (no outer @Transactional)                    |
|  - Collects multi-source evidence via EvidenceCollector                       |
|  - Computes belief & plausibility via TrustAdaptiveFusionEngine               |
|  - Evaluates action threshold via ThresholdRecoveryDecisionEngine             |
|  - Executes terminal transition via RecoveryExecutionService                  |
|  - Reconciles resource reservations via ResourceReconciliationService         |
+-------------------------------------------------------------------------------+
        |                     |                    |                   |
        v                     v                    v                   v
+---------------+     +---------------+    +---------------+   +---------------+
|   Evidence    |     |    Fusion     |    |   Decision    |   | Reconciliation|
|   Collector   |     |    Engine     |    |  & Execution  |   |    Service    |
+---------------+     +---------------+    +---------------+   +---------------+
```

### 2.1 Component Breakdown

| Component | Layer | Primary Responsibility |
|---|---|---|
| `RecoveryWorker` | Server / Engine | Scheduled runner (`@Scheduled`). Executes dual housekeeping, queries and atomically claims candidates from `StuckTransactionDetector`, catches per-candidate exceptions, and reports cycle statistics (`RecoveryCycleResult`). |
| `AutonomousRecoveryPipeline` | Server / Engine | Pure workflow coordinator. Accepts a claimed `transactionId`, drives evidence collection, fusion, decision evaluation, execution, and resource reconciliation, returning `RecoveryPipelineResult`. |
| `StuckTransactionDetector` | Server / Engine | Evaluates age thresholds (`taef.recovery.stuck-threshold`), computes exponential backoff (`next_retry_at`), executes atomic claim queries, and escalates exhausted candidates to `MANUAL_ESCALATION`. |
| `ResourceManager` | Core / Server | Manages physical resource locks and leases. Exposes `reclaimExpired()` to automatically free reservations whose TTL elapsed. |
| `RecoveryExecutionService` | Server / Engine | Atomically updates transaction state to `COMMITTED` or `ROLLED_BACK` (or escalates on ambiguity), recording immutable audit events. |
| `ResourceReconciliationService` | Server / Engine | Reconciles local resource reservations: transitions `RESERVED` $\to$ `RELEASED` for committed transactions, and `RESERVED` $\to$ `CANCELLED` (with local physical resource restored to `AVAILABLE`) for aborted/rolled-back transactions. |

---

## 3. Runtime Execution Flow & Lifecycle Sequence

Every recovery cycle follows an unvarying, deterministic lifecycle sequence:

```
[Start Recovery Cycle]
         |
         +--> Step 1: Housekeeping Phase
         |        |
         |        +--> resourceManager.reclaimExpired()
         |        |      (Releases resource locks held past TTL)
         |        |
         |        +--> stuckTransactionDetector.escalateExhaustedTransactions()
         |               (Finds transactions with retry_count >= maxAttempts,
         |                transitions to MANUAL_ESCALATION)
         |
         +--> Step 2: Candidate Discovery & Atomic Claim
         |        |
         |        +--> stuckTransactionDetector.findStuckInDoubt(threshold, batchSize)
         |        |      (Selects IN_DOUBT transactions where next_retry_at <= now())
         |        |
         |        +--> For each candidate in batch:
         |               stuckTransactionDetector.claimCandidateForRetry(id)
         |               (Atomically updates next_retry_at & increments retry_count)
         |
         +--> Step 3: Per-Candidate Pipeline Execution
                  |
                  +--> autonomousRecoveryPipeline.processTransaction(claimedId)
                         |
                         +--> 3a. Collect Evidence from registered sources
                         +--> 3b. Fuse Evidence (Trust-weighted belief & plausibility)
                         +--> 3c. Evaluate Decision (COMMIT vs ROLLBACK vs ESCALATE)
                         +--> 3d. Execute Recovery (Transition transaction state & audit)
                         +--> 3e. Reconcile Resources (RELEASE or CANCEL reservations)
                         |
                         +--> [Returns RecoveryPipelineResult]
```

### 3.1 Step-by-Step Sequence Details

1. **Dual Housekeeping:**
   - **Expired Lease Reclamation:** Any reservation whose lease expired before transaction resolution is claimed and released back to `AVAILABLE`. This prevents deadlocks if a crashed participant never returns.
   - **Retry Exhaustion Escalation:** Transactions that have reached or exceeded `maxAttempts` (configured default: 3 attempts) are moved from `IN_DOUBT` to `MANUAL_ESCALATION` with reason `"Retry budget exhausted"`. This halts futile background polling and alerts operations.

2. **Candidate Discovery & Atomic Claim:**
   - Candidates are queried using PostgreSQL index-friendly filters:
     ```sql
     WHERE status = 'IN_DOUBT'
       AND updated_at <= :cutoff
       AND (next_retry_at IS NULL OR next_retry_at <= :now)
     LIMIT :batchSize
     ```
   - Each discovered candidate is claimed via `claimCandidateForRetry()`. This increments `retry_count` and sets the next exponential backoff window (`now + initialBackoff * backoffMultiplier^(retry_count)`).
   - If a concurrent worker claimed the row in the microsecond between discovery and claim, the claim update returns 0 rows modified, and this worker skips the transaction cleanly.

3. **Autonomous Pipeline Execution (`processTransaction`):**
   - **Evidence Collection:** Invokes `EvidenceCollector.collectEvidence(txId)`. Probes remote participant nodes and transaction logs.
   - **Mathematical Fusion:** Passes evidence to `TrustAdaptiveFusionEngine.fuse()`. Calculates combined belief $Bel(\text{COMMIT})$, belief $Bel(\text{ABORT})$, and epistemic uncertainty $Uncertainty$.
   - **Decision Evaluation:** Passes fusion output to `ThresholdRecoveryDecisionEngine.evaluate()`.
     - High confidence commit $\to$ `COMMIT`
     - High confidence abort $\to$ `ROLLBACK`
     - Insufficient confidence or conflict $\to$ `MANUAL_ESCALATION`
   - **State Execution:** Invokes `RecoveryExecutionService.executeRecovery(txId, decision)`. Persists the final state in PostgreSQL and writes an immutable audit record.
   - **Resource Reconciliation:** If the transaction committed or rolled back, invokes `ResourceReconciliationService.reconcileResources(txId)`.
     - For `COMMITTED`: Releases reservation (`RELEASED`).
     - For `ROLLED_BACK`: Compensates and cancels reservation (`CANCELLED`), setting physical resource back to `AVAILABLE`.

---

## 4. Concurrency, Locking & Transaction Boundaries

### 4.1 Why `AutonomousRecoveryPipeline` is NOT `@Transactional`

A frequent architectural anti-pattern in background job design is placing `@Transactional` at the top-level orchestrator method. In TAEF, `AutonomousRecoveryPipeline.processTransaction()` is **deliberately non-transactional**.

Consider what would happen if `processTransaction` were wrapped in `@Transactional`:
```
[OUTER TRANSACTION BEGINS]
  1. Evidence collected & persisted
  2. Transaction updated: IN_DOUBT -> COMMITTED
  3. Immutable audit event written
  4. Resource reconciliation attempted
     -> Fails due to transient network timeout on external participant API!
[OUTER TRANSACTION ROLLS BACK]
```
If the outer transaction rolled back:
1. The transaction status would revert from `COMMITTED` to `IN_DOUBT`.
2. The audit trail of the decision would vanish.
3. In reality, external systems might have already acted upon the commit!
4. The database state and reality would become permanently desynchronized.

**TAEF's Architectural Solution:**
- `processTransaction()` does not declare `@Transactional`.
- Each individual phase runs in its own discrete, bounded database transaction:
  - Step 1: `EvidenceRepository.saveAll()` commits independently.
  - Step 2: `RecoveryExecutionService.executeRecovery()` commits the state change (`COMMITTED`) and audit log in a dedicated transaction block.
  - Step 3: `ResourceReconciliationService.reconcileResources()` commits reservation updates in its own transaction block.
- If reconciliation encounters an error, the transaction remains validly `COMMITTED`, and the error is cleanly reported in `RecoveryPipelineResult.failed(...)` for subsequent retry or administrative review.

### 4.2 Row-Level Atomic Claiming (Preventing Worker Races)

When running multiple instances of `taef-server` behind a load balancer, multiple worker threads concurrently run `runRecoveryCycle()`. To prevent double-processing and split-brain execution, TAEF relies on PostgreSQL row-level atomic claiming:

```sql
UPDATE transactions
SET retry_count = retry_count + 1,
    next_retry_at = :nextRetryAt,
    updated_at = :now
WHERE transaction_id = :id
  AND status = 'IN_DOUBT'
  AND retry_count = :expectedRetryCount
```

#### Why This Is Race-Free:
1. **Row Lock During Update:** When Worker A issues this statement, PostgreSQL locks the specific tuple.
2. **Predicate Invalidation:** If Worker B simultaneously attempts to claim the same ID, Worker B blocks until Worker A commits. When Worker B resumes, `retry_count` no longer matches `:expectedRetryCount` (or `status` is no longer `IN_DOUBT`).
3. **Zero Rows Affected:** Worker B receives `updatedRows == 0`.
4. **Immediate Abandonment:** Worker B detects `updatedRows == 0`, immediately drops the candidate, and proceeds to the next candidate in its batch without doing any duplicate work.

### 4.3 Zero Double-Increment Invariant

A subtle off-by-one error in retry managers is the **double-increment race**:
- The worker claims candidate (increments `retry_count` from 0 to 1).
- The pipeline processes candidate and fails.
- The pipeline or error handler increments `retry_count` again (from 1 to 2).

In TAEF, `retry_count` represents **attempts initiated**. `claimCandidateForRetry()` performs the sole increment for the cycle. If the pipeline succeeds, the transaction transitions out of `IN_DOUBT` to a terminal state (`COMMITTED`/`ROLLED_BACK`), making `retry_count` irrelevant. If the pipeline encounters an exception, the next retry time is already set by the claim step, ensuring deterministic exponential backoff without double counting.

---

## 5. Error Handling & Per-Candidate Exception Isolation

A resilient background worker must never allow an exception thrown by one candidate to abort the processing of remaining candidates in the same batch.

```java
// RecoveryWorker.java: Bounded batch execution with error isolation
for (TransactionEntity candidate : candidates) {
    String txId = candidate.getTransactionId().toString();
    try {
        boolean claimed = stuckTransactionDetector.claimCandidateForRetry(txId);
        if (!claimed) {
            log.debug("Candidate {} was claimed concurrently by another worker", txId);
            continue;
        }

        AutonomousRecoveryPipeline.RecoveryPipelineResult result =
                autonomousRecoveryPipeline.processTransaction(txId);

        if (result.isSuccess()) {
            processedCount++;
        } else {
            failedCount++;
            log.warn("Autonomous recovery pipeline completed with failure for {}: {}",
                    txId, result.getErrorMessage());
        }
    } catch (Exception ex) {
        failedCount++;
        log.error("Unhandled exception during autonomous recovery of candidate {}: {}",
                txId, ex.getMessage(), ex);
    }
}
```

### 5.1 Fault Scenarios & System Reactions

| Failure Scenario | Component Handling | System Outcome |
|---|---|---|
| Evidence source unreachable (HTTP timeout / 503) | `EvidenceCollectorImpl` catches `EvidenceSourceException` per source | Remaining sources collected; fusion runs with available evidence. If total weight insufficient, safely escalates to `MANUAL_ESCALATION`. |
| Conflicting evidence (participant says COMMIT, coordinator says ABORT) | `ThresholdRecoveryDecisionEngine` evaluates confidence vs uncertainty | Fails confidence threshold; safely transitions to `MANUAL_ESCALATION`. |
| Unhandled runtime error in pipeline (e.g. OOM or DB transient blip) | Outer `try/catch` in `RecoveryWorker.runRecoveryCycle()` | Logged as error; candidate remains in current state with future `next_retry_at`; next candidate in batch is processed normally. |
| Retry budget exceeded (`retry_count >= maxAttempts`) | Housekeeping in `stuckTransactionDetector.escalateExhaustedTransactions()` | Transaction atomically transitioned to `MANUAL_ESCALATION` with reason `"Retry budget exhausted"`. Removed from worker candidate queue. |
| Reservation lease expires before transaction completion | Housekeeping in `resourceManager.reclaimExpired()` | Expired reservation marked `EXPIRED`, physical resource unlocked to `AVAILABLE`. |

---

## 6. Verification & Test Suite Summary

Phase 9 verified the entire autonomous pipeline across unit test suites (mocking and stubs) and full integration test suites (running real PostgreSQL in Testcontainers).

### 6.1 Unit Test Coverage

1. **`AutonomousRecoveryPipelineTest` (6 unit tests):**
   - Validates pipeline flow for unanimous `COMMITTED` evidence.
   - Validates pipeline flow for unanimous `ABORTED` evidence.
   - Validates pipeline flow for ambiguous evidence resulting in `MANUAL_ESCALATION`.
   - Validates proper failure encapsulation when recovery execution throws an exception.
   - Validates proper failure encapsulation when resource reconciliation fails.
   - Validates graceful handling of non-existent transaction IDs.

2. **`RecoveryWorkerTest` (5 unit tests):**
   - Validates processing of all claimed candidates in a batch.
   - Validates exception isolation (candidate 1 throws unchecked runtime exception; candidate 2 finishes successfully).
   - Validates dual housekeeping execution before batch processing.
   - Validates strict adherence to `batchSize` limits.
   - Validates disabled scheduled sweep gate (`taef.recovery.worker.enabled: false`).

### 6.2 Testcontainers PostgreSQL Integration Tests

**`RecoveryWorkerIT` (5 integration tests with real PostgreSQL):**
1. `testAutonomousPipeline_EndToEndCommitRecovery`: Inserts in-doubt transaction, configures simulator evidence source reporting commit, runs cycle, asserts state `COMMITTED` and reservation status `RELEASED`.
2. `testAutonomousPipeline_EndToEndCompensateRecovery`: Inserts in-doubt transaction, configures simulator evidence source reporting abort, runs cycle, asserts state `ROLLED_BACK` and reservation status `CANCELLED`.
3. `testAutonomousPipeline_RetryBackoffExhaustionToManualEscalation`: Inserts transaction at `retry_count = 3`, runs cycle, asserts transaction escalated to `MANUAL_ESCALATION` with audit reason `"Retry budget exhausted"`.
4. `testAutonomousPipeline_ExceptionIsolationBetweenTransactions`: Inserts two in-doubt transactions. Transaction 1 induces an evidence error, transaction 2 has valid commit evidence. Verifies transaction 1 fails safely, while transaction 2 completes commit and resource release.
5. `testAutonomousPipeline_LeaseReclamationHousekeeping`: Inserts expired reservation lease, runs recovery cycle, verifies reservation marked `EXPIRED` and physical resource status restored to `AVAILABLE`.

---

## 7. Key Architecture Decisions & Trade-Offs

### Decision 1: Dedicated `AutonomousRecoveryPipeline` vs. Inline in `RecoveryWorker`
- **Choice:** Dedicated `AutonomousRecoveryPipeline` service.
- **Rationale:** Separation of concerns. `RecoveryWorker` is strictly an operational scheduler responsible for batching, concurrency rate-limiting, and error boundaries. The recovery pipeline represents the business logic of evidence aggregation and resolution. This decoupling enables calling the pipeline programmatically from other triggers (e.g. Kafka event listener or administrator CLI) without modifying worker logic.

### Decision 2: Spring `@Scheduled` vs. External Message Broker / Distributed Job Scheduler (Quartz / Temporal)
- **Choice:** Built-in Spring `@Scheduled` with configurable millisecond delay and synchronous test hook (`runRecoveryCycle()`).
- **Rationale:** Minimizes external infrastructure dependencies for the core engine while providing complete autonomy. Because database row-level locking coordinates candidate claims, multiple `@Scheduled` worker instances can safely run in parallel without requiring Quartz clustered locks or Redis-based distributed schedulers.

### Decision 3: Atomic Claiming Query vs. `SELECT FOR UPDATE SKIP LOCKED`
- **Choice:** Single atomic `UPDATE ... WHERE status = 'IN_DOUBT' AND retry_count = :expectedCount` returning updated row count.
- **Rationale:** `SELECT FOR UPDATE SKIP LOCKED` requires keeping a database connection and transaction open during the entire candidate evaluation. In contrast, an atomic `UPDATE` claims the row in milliseconds and immediately commits the new `next_retry_at`, freeing the database connection during the potentially slow evidence-gathering network phase.

---

## 8. Technical Viva & System Design Interview Questions

### Q1: In distributed transaction processing, why is an in-doubt transaction considered the most dangerous failure mode?
**Answer:**
An in-doubt transaction occurs when participants have voted `PREPARED` in Phase 1 of Two-Phase Commit (2PC) and placed local resource locks, but have not received the coordinator's commit or abort directive due to network partition or coordinator crash.
It is dangerous because:
1. **Resource Lock Starvation:** Participants cannot unilaterally commit or abort without risking data inconsistency (violating atomicity). They must hold resource locks indefinitely, blocking all concurrent transactions attempting to access those resources.
2. **Cascading Failure:** Stranded locks quickly exhaust database connection pools, thread pools, and memory, cascading the localized failure across the entire distributed system.
3. **Split-Brain Risk:** If participants prematurely abort while the coordinator committed elsewhere, distributed state becomes permanently corrupted.

---

### Q2: Why did TAEF adopt a mathematical Evidence Fusion Engine (Dempster-Shafer theory) rather than a simple majority vote?
**Answer:**
Majority voting assumes all voting sources are equally reliable, independent, and reporting current data. In real-world distributed architectures:
1. **Heterogeneous Reliability:** A distributed consensus log (e.g. Raft) is far more trustworthy than an ephemeral microservice log or client-side retry cache.
2. **Temporal Decay:** Stale evidence gathered 60 seconds ago is less trustworthy than fresh evidence gathered 200 milliseconds ago.
3. **Epistemic Uncertainty:** Majority voting cannot distinguish between *conflicting evidence* (Node A says Commit, Node B says Abort) and *absence of evidence* (neither node has reported yet). Dempster-Shafer theory explicitly models uncertainty ($m(\Theta)$) and computes independent belief and plausibility bounds, allowing TAEF to detect when it lacks sufficient confidence and escalate to manual review rather than guessing wrong.

---

### Q3: Explain why `AutonomousRecoveryPipeline.processTransaction()` must not be annotated with `@Transactional`.
**Answer:**
If `processTransaction()` were annotated with `@Transactional`, the entire recovery sequence—evidence persisting, transaction state progression, audit logging, and resource reconciliation—would participate in a single database transaction.
If resource reconciliation fails (e.g. an external participant's compensation webhook times out):
1. The entire transaction rolls back.
2. The transaction state in the coordinator reverts to `IN_DOUBT`.
3. Any audit record of why the decision was taken is deleted.
4. If the decision was `COMMIT`, remote participants may have already committed, resulting in a catastrophic split-brain where the coordinator believes the transaction is in-doubt while participants have committed.
By keeping the outer pipeline non-transactional, each stage commits atomically: the state transition and audit log commit first, and resource reconciliation runs in a subsequent transaction with its own independent retry semantics.

---

### Q4: How does TAEF guarantee that two concurrent `RecoveryWorker` instances running on different Kubernetes pods will not process the same stuck transaction?
**Answer:**
TAEF enforces multi-node mutual exclusion at the database engine level via atomic optimistic claiming in `TransactionRepository.claimCandidateForRetry()`:
```sql
UPDATE transactions
SET retry_count = retry_count + 1,
    next_retry_at = :nextRetryAt,
    updated_at = :now
WHERE transaction_id = :id
  AND status = 'IN_DOUBT'
  AND retry_count = :expectedRetryCount
```
When Pod A and Pod B both find candidate `T1` with `retry_count = 0`:
1. Both attempt to execute the update. PostgreSQL acquires a row-level write lock for the first statement to reach the engine (say, Pod A).
2. Pod A updates `retry_count = 1` and commits. JDBC returns `1` row affected.
3. Pod B acquires the lock and evaluates the `WHERE` clause. Since `retry_count` is now `1` (no longer `0`), the predicate evaluates to false.
4. Pod B receives `0` rows affected, immediately discards the candidate, and proceeds to the next candidate without performing any redundant pipeline work.

---

### Q5: What is the "Double Increment Problem" in retry engines, and how does TAEF prevent it?
**Answer:**
The double-increment problem occurs when retry counter increments are split across multiple failure handling paths:
1. The candidate claimer increments `retry_count` from 0 to 1 before processing.
2. The candidate fails during processing, and the failure handler or catch block increments `retry_count` again from 1 to 2.
This causes the retry budget to deplete twice as fast as intended (e.g., reaching `maxAttempts=3` after only 2 actual execution attempts).
TAEF prevents this by defining `retry_count` strictly as **"attempts initiated"**. The only code path that modifies `retry_count` is `claimCandidateForRetry()`. Failure handlers in `AutonomousRecoveryPipeline` and `RecoveryWorker` record errors and log diagnostics, but never touch `retry_count`.

---

### Q6: What is the purpose of Dual Housekeeping in `RecoveryWorker`, and why is it executed before candidate processing?
**Answer:**
Dual Housekeeping performs two essential maintenance operations at the start of every recovery sweep:
1. `resourceManager.reclaimExpired()`: Scans the `resource_reservations` table for reservations whose lease TTL (`expires_at`) has elapsed. It marks the reservations `EXPIRED` and resets the physical resource to `AVAILABLE`.
2. `stuckTransactionDetector.escalateExhaustedTransactions()`: Identifies in-doubt transactions that have exhausted their retry budget (`retry_count >= maxAttempts`) and transitions them to `MANUAL_ESCALATION`.

**Why execute before candidate processing:**
- If an exhausted transaction remained in the queue, `findStuckInDoubt()` might claim it again, wasting worker batch bandwidth on transactions that have already exceeded policy limits.
- If expired leases are not reclaimed, candidates waiting for resources to become available might fail repeatedly due to lock conflicts. Reclaiming orphaned resources first ensures maximum system throughput.

---

### Q7: If a transaction transitions to `COMMITTED`, what happens during resource reconciliation? What happens if it transitions to `ROLLED_BACK`?
**Answer:**
Resource reconciliation aligns local physical resources with the terminal transaction outcome:
- **Case `COMMITTED`:** The transaction completed successfully.
  - The `resource_reservations` row transitions from `RESERVED` to `RELEASED`.
  - The physical resource in `resources` remains held or transitions to its updated committed state as defined by the application.
- **Case `ROLLED_BACK`:** The transaction was aborted or compensated.
  - The `resource_reservations` row transitions from `RESERVED` to `CANCELLED`.
  - The physical resource in `resources` transitions from `RESERVED` back to `AVAILABLE`, allowing other pending transactions to acquire it immediately.

---

### Q8: What happens when an evidence source experiences a network timeout during autonomous recovery? Does the entire pipeline crash?
**Answer:**
No. `EvidenceCollectorImpl` wraps each individual registered `EvidenceSource` in an isolated `try/catch` block:
1. If Source A times out, `EvidenceCollectorImpl` catches `EvidenceSourceException`, logs a warning, and continues polling Source B and Source C.
2. The collected evidence set contains the available observations from B and C.
3. The `TrustAdaptiveFusionEngine` fuses the available evidence. Since Source A is missing, the total evidence weight is lower, and the calculated epistemic uncertainty ($m(\Theta)$) is higher.
4. If B and C provide sufficient evidence exceeding the decision threshold, recovery proceeds autonomously. If the uncertainty exceeds tolerance, `ThresholdRecoveryDecisionEngine` safely returns `MANUAL_ESCALATION` rather than taking a reckless action.

---

### Q9: Why is `runRecoveryCycle()` exposed as a public synchronous method alongside `@Scheduled scheduledSweep()`?
**Answer:**
Testing background scheduled tasks that run asynchronously (e.g. every 5 seconds) in automated test pipelines is inherently brittle:
- Relying on `Thread.sleep()` causes slow, non-deterministic, flaky tests.
- Polling via Awaitility introduces timing race conditions.
By exposing `runRecoveryCycle()` as a public synchronous method:
1. Unit and integration tests can execute a complete recovery cycle deterministically on the calling thread.
2. The exact state changes can be asserted immediately upon method return without any sleep timers.
3. In production, `@Scheduled scheduledSweep()` simply delegates to `runRecoveryCycle()` if `taef.recovery.worker.enabled` is true.

---

### Q10: How does TAEF ensure idempotent execution if a recovery decision is re-executed for an already completed transaction?
**Answer:**
Idempotency is enforced through two protective layers:
1. **State Machine Invariants (`StateTransitionValidator`):** Terminal states (`COMMITTED`, `ROLLED_BACK`, `MANUAL_ESCALATION`) are sinks. Attempting to transition a `COMMITTED` transaction to `COMMITTED` or `ROLLED_BACK` throws an `InvalidStateTransitionException`.
2. **Optimistic Locking & State Guards in `RecoveryExecutionService`:**
   Before updating a transaction, `RecoveryExecutionService` re-reads the latest committed state from PostgreSQL. If the transaction has already reached the desired terminal state or has moved beyond `IN_DOUBT`, the execution service returns a no-op success result, preventing duplicate events and avoiding duplicate resource release calls.
