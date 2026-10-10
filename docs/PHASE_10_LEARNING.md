# TAEF Phase 10 — Operational Observability & Demonstration Suite Guide

## 1. Executive Overview & Problem Statement

### 1.1 The Operational Observability Blind Spot in Autonomous Recovery Engines
In Phases 1 through 9, the Trust-Adaptive Evidence Fusion Engine for Distributed Transaction Recovery (TAEF) evolved from mathematical theory into an autonomous background recovery daemon. However, deploying an autonomous self-healing recovery daemon into production introduces critical operational risks if the system remains a "black box":
1. **Silent Failures and Dormant Loops:** Without real-time worker introspection, operators cannot determine whether the background recovery worker is actively executing cycles, hung on a database lock, or failing repeatedly during candidate claiming.
2. **Untracked Housekeeping Health:** Expired resource lease reclamation and retry-exhausted transaction escalations operate continuously in background cycles. Operators need instantaneous visibility into how many leases are currently held, how many have expired, and whether housekeeping is preventing lease lock exhaustion.
3. **Fragmented Audit Visibility:** Investigating an individual distributed transaction's recovery journey previously required querying four separate database tables (`transactions`, `transaction_events`, `evidence`, and `resource_reservations`) across disparate timestamps. There was no single, deterministic timeline articulating why a specific recovery decision was made and what mathematical fusion evidence justified it.
4. **Demonstrability and Validation Challenges:** Demonstrating complex distributed transaction failure scenarios—such as transient commit partitions, permanent downstream aborts, and contradictory evidence escalation—required tedious manual scripting and environment manipulation.

### 1.2 Phase 10 Solution: High-Performance In-Memory Diagnostics & Unified Audit
Phase 10 completes **Milestone v1.0** of TAEF by delivering enterprise-grade operational observability and an automated demonstration suite:
- **Thread-Safe In-Memory Metrics:** An atomic, lock-free `RecoveryMetricsRegistry` embedded into the `RecoveryWorker` lifecycle tracks cycle counts, durations, recoveries attempted/completed/compensated/escalated, and housekeeping operations without adding database overhead or schema migrations.
- **Read-Only Native REST Diagnostics:** Endpoints `GET /diagnostics/worker`, `GET /diagnostics/metrics`, and `GET /diagnostics/leases` provide instant operational telemetry for load balancers, monitoring daemons, and SRE dashboards without triggering background recovery actions.
- **Unified Chronological Transaction Audit:** Endpoint `GET /transactions/{id}/audit` consolidates historical transaction state transitions, evidence captures, and current resource reservations into a strictly ordered timeline, augmented by derived on-the-fly Dempster-Shafer fusion and recovery decision evaluations.
- **Automated Demonstration Suite:** A feature-gated `DemonstrationService` and `DemoController` (`POST /demo/scenarios/{scenarioName}`) allows operators and evaluators to trigger three canonical distributed recovery scenarios on demand:
  1. `transient-success` (network blip recovered to `COMPLETED` with committed reservations),
  2. `permanent-failure` (downstream abort verified and compensated to `COMPENSATED` with released reservations),
  3. `conflicting-escalation` (conflicting evidence yielding retry exhaustion and escalation to `MANUAL_ESCALATION`).

---

## 2. Architecture & Component Responsibilities

The Phase 10 architecture extends TAEF with non-intrusive observability layers and an isolated demonstration framework.

```
+---------------------------------------------------------------------------------------------------+
|                                      OPERATOR / MONITORING REST API                               |
+---------------------------------------------------------------------------------------------------+
       |                                   |                              |                     |
 GET /diagnostics/worker         GET /diagnostics/metrics       GET /diagnostics/leases   GET /audit
       |                                   |                              |                     |
       v                                   v                              v                     v
+-------------------------------+  +-------------------------------+  +-----------------+  +-------------------------+
|     DiagnosticsController     |  |     DiagnosticsController     |  | DiagnosticsCtrl |  | TransactionAuditCtrl    |
| - worker enabled/batch/thresh |  | - queries in-memory snapshot  |  | - reservation   |  | - queries events,       |
| - last cycle status/duration  |  | - atomic counters read        |  |   counts by     |  |   evidence, leases      |
+-------------------------------+  +-------------------------------+  |   status        |  | - evaluates fusion/dec  |
       |                                   |                          +-----------------+  +-------------------------+
       |                                   |                                   |                        |
       v                                   v                                   v                        v
+------------------------------------------------------------------+  +-----------------+  +-------------------------+
|                      RecoveryMetricsRegistry                     |  | ResourceReserv- |  | TransactionAuditService |
| - LongAdder / AtomicReference counters                           |  | ationRepository |  | - deterministic sort    |
| - Cycle timestamp & duration tracking                            |  +-----------------+  | - factual vs derived    |
+------------------------------------------------------------------+                       +-------------------------+
       ^
       | records during cycles
       |
+------------------------------------------------------------------+
|                          RecoveryWorker                          |
| - records retries scheduled, cycle durations, errors             |
| - records recoveries attempted, completed, compensated, escalated|
| - records leases reclaimed & exhausted transactions escalated    |
+------------------------------------------------------------------+
```

### 2.1 Component Interaction Overview
1. **`RecoveryMetricsRegistry` (`com.taef.server.observability`):**
   - In-memory thread-safe singleton component.
   - Utilizes `AtomicLong` counters and `AtomicReference` cycle status objects.
   - Completely non-blocking and lock-free; adds sub-microsecond overhead to recovery worker loops.
   - Provides immutable `RecoveryMetricsSnapshot` objects ensuring read consistency across concurrent scrapes.
2. **`DiagnosticsController` (`com.taef.server.controller`):**
   - Purely read-only REST controller under `/diagnostics`.
   - Exposes worker state, operational metrics, and lease breakdowns.
   - Guarded against triggering recovery cycles or modifying database state.
3. **`TransactionAuditService` (`com.taef.server.observability`):**
   - Reuses existing persisted records (`transactions`, `transaction_events`, `evidence`, `resource_reservations`) without Flyway migrations.
   - Synthesizes chronological timeline items with deterministic secondary tie-breakers (`id` and event type ordering).
   - Dynamically evaluates the latest trust-weighted Dempster-Shafer fusion result and recovery decision rule without side effects.
4. **`DemonstrationService` & `DemoController` (`com.taef.server.demo`):**
   - Feature-flagged behind `taef.demo.enabled: false` (default disabled in production).
   - Provides programmatic scenario setup with simulated participant evidence.
   - Clears test evidence sources to prevent cross-scenario pollution and records operational metrics.

---

## 3. Operational Telemetry & Metrics Deep Dive

### 3.1 Metric Definitions & Increment Rules

| Metric Name | Type | Increment Trigger / Rule | Reset Behavior |
|---|---|---|---|
| `cycles_executed_total` | `AtomicLong` | Incremented at the start of every recovery worker cycle (scheduled or manual). | Resets on server restart or `metricsRegistry.reset()`. |
| `cycles_failed_total` | `AtomicLong` | Incremented when an unhandled exception aborts a cycle (e.g., database connectivity loss during discovery). | Resets on server restart or `metricsRegistry.reset()`. |
| `retries_scheduled_total` | `AtomicLong` | Incremented when `StuckTransactionDetector.claimAndScheduleRetry()` successfully claims a stuck candidate. | Resets on server restart or `metricsRegistry.reset()`. |
| `recoveries_attempted_total` | `AtomicLong` | Incremented immediately prior to invoking `AutonomousRecoveryPipeline.processTransaction()`. | Resets on server restart or `metricsRegistry.reset()`. |
| `recoveries_completed_total` | `AtomicLong` | Incremented when pipeline execution successfully transitions transaction to `COMPLETED`. | Resets on server restart or `metricsRegistry.reset()`. |
| `recoveries_compensated_total`| `AtomicLong` | Incremented when pipeline execution successfully transitions transaction to `COMPENSATED`. | Resets on server restart or `metricsRegistry.reset()`. |
| `recoveries_escalated_total` | `AtomicLong` | Incremented when pipeline execution terminates in `MANUAL_ESCALATION`. | Resets on server restart or `metricsRegistry.reset()`. |
| `leases_reclaimed_total` | `AtomicLong` | Incremented by the count of expired reservation leases released during cycle housekeeping. | Resets on server restart or `metricsRegistry.reset()`. |
| `exhausted_escalated_total` | `AtomicLong` | Incremented by the count of retry-exhausted transactions transitioned to `MANUAL_ESCALATION` during cycle housekeeping. | Resets on server restart or `metricsRegistry.reset()`. |
| `last_cycle_status` | `AtomicReference` | `IDLE`, `RUNNING`, `SUCCESS`, or `FAILED`. Updated atomically at cycle transitions. | Initialized to `IDLE`. |
| `last_cycle_start_time` | `AtomicReference` | ISO-8601 timestamp of when the last cycle began. | Initialized to `null`. |
| `last_cycle_end_time` | `AtomicReference` | ISO-8601 timestamp of when the last cycle completed. | Initialized to `null`. |
| `last_cycle_duration_ms` | `AtomicLong` | Duration of the last executed cycle in milliseconds. | Initialized to `0`. |

### 3.2 Thread-Safety and Memory Model Considerations
- **No Shared Mutable State:** All metrics use JDK `java.util.concurrent.atomic` primitives (`AtomicLong`, `AtomicReference`).
- **Snapshot Immutability:** When `GET /diagnostics/metrics` is queried, `metricsRegistry.getSnapshot()` constructs a Java record containing copies of all atomic values at that moment. This guarantees consistent response payloads without holding locks.
- **Zero Overhead on Normal Path:** Updating atomic longs avoids database I/O, network hops, and thread contention, ensuring TAEF's recovery throughput remains bounded strictly by participant network latency and database connection pool capacity.

---

## 4. Diagnostics REST API Contracts

### 4.1 Worker Status: `GET /diagnostics/worker`
Provides operational health, worker scheduling status, and last execution details.

**Sample Response (`200 OK`):**
```json
{
  "enabled": true,
  "batchSize": 10,
  "stuckThresholdSeconds": 30,
  "lastCycleStatus": "SUCCESS",
  "lastCycleStartTime": "2026-10-10T11:45:00.120Z",
  "lastCycleEndTime": "2026-10-10T11:45:00.450Z",
  "lastCycleDurationMs": 330,
  "totalCyclesExecuted": 142,
  "totalCyclesFailed": 0
}
```

### 4.2 Metrics Telemetry: `GET /diagnostics/metrics`
Provides cumulative performance and outcome metrics since application launch.

**Sample Response (`200 OK`):**
```json
{
  "cyclesExecuted": 142,
  "cyclesFailed": 0,
  "retriesScheduled": 58,
  "recoveriesAttempted": 58,
  "recoveriesCompleted": 42,
  "recoveriesCompensated": 12,
  "recoveriesEscalated": 4,
  "leasesReclaimed": 9,
  "exhaustedTransactionsEscalated": 4,
  "lastCycleDurationMs": 330
}
```

### 4.3 Lease Breakdown: `GET /diagnostics/leases`
Queries PostgreSQL `resource_reservations` to provide an instant count of active, expired, committed, and released reservations.

**Sample Response (`200 OK`):**
```json
{
  "totalReservations": 84,
  "activeReserved": 12,
  "expiredReserved": 2,
  "committed": 56,
  "released": 14
}
```

---

## 5. Unified Transaction Audit Timeline (`GET /transactions/{id}/audit`)

### 5.1 Factual History vs. Derived State Evaluation
A foundational design principle of TAEF's audit model is the strict separation of **Recorded Facts** from **Derived Projections**:
- **Recorded Facts (`timeline`):**
  - Concrete historical database rows written at specific timestamps.
  - Event types include `STATE_TRANSITION`, `EVIDENCE_OBSERVED`, and `RESERVATION_CREATED`.
  - Ordered deterministically by timestamp ascending, with primary key ID tie-breaking.
- **Derived Evaluations (`latestFusion`, `latestDecision`):**
  - Evaluated on-the-fly using the transaction's collected evidence.
  - Expresses what the Trust-Adaptive Evidence Fusion Engine calculates *given the evidence currently present*.
  - Clearly documented as an evaluation snapshot, avoiding deceptive claims of historical reconstruction if new evidence was subsequently recorded.

### 5.2 Deterministic Ordering Algorithm
When synthesizing events from multiple tables:
```
Primary Sort:   event.timestamp ASC
Secondary Sort: eventType priority (STATE_TRANSITION -> EVIDENCE_OBSERVED -> RESERVATION_CREATED)
Tertiary Sort:  event.id ASC (UUID alphanumeric comparison)
```
This guarantees that repeated queries against identical database states always produce an identical timeline ordering.

### 5.3 Audit API Response Payload Structure

**Sample Response (`200 OK`):**
```json
{
  "transaction": {
    "transactionId": "7b0a88bf-12cf-4a30-8041-325d7e5d22f1",
    "orderId": "DEMO-ORDER-SUCCESS",
    "status": "COMPLETED",
    "createdAt": "2026-10-10T11:40:00Z",
    "updatedAt": "2026-10-10T11:40:02Z",
    "retryCount": 0,
    "nextRetryAt": null
  },
  "timeline": [
    {
      "id": "11111111-...",
      "timestamp": "2026-10-10T11:40:00.100Z",
      "eventType": "STATE_TRANSITION",
      "summary": "State changed to RUNNING",
      "description": "Order processing started",
      "source": "COORDINATOR",
      "metadata": {}
    },
    {
      "id": "22222222-...",
      "timestamp": "2026-10-10T11:40:00.500Z",
      "eventType": "STATE_TRANSITION",
      "summary": "State changed to IN_DOUBT",
      "description": "Network timeout during coordinator commit call",
      "source": "COORDINATOR",
      "metadata": {}
    },
    {
      "id": "33333333-...",
      "timestamp": "2026-10-10T11:40:01.200Z",
      "eventType": "EVIDENCE_OBSERVED",
      "summary": "Evidence observed from sim-payment-success",
      "description": "ReportedState: SUCCESS (Reliability: 0.95)",
      "source": "sim-payment-success",
      "metadata": {
        "reportedState": "SUCCESS",
        "reliability": 0.95
      }
    },
    {
      "id": "44444444-...",
      "timestamp": "2026-10-10T11:40:02.100Z",
      "eventType": "STATE_TRANSITION",
      "summary": "State changed to COMPLETED",
      "description": "Autonomous recovery completed with resource reconciliation",
      "source": "RECOVERY_PIPELINE",
      "metadata": {}
    }
  ],
  "latestFusion": {
    "available": true,
    "beliefSuccess": 0.95,
    "beliefFailure": 0.0,
    "uncertainty": 0.05,
    "conflict": 0.0,
    "decidedState": "SUCCESS",
    "summary": "Fusion completed with 1 evidence items: decidedState=SUCCESS (belief=0.950, uncertainty=0.050, conflict=0.000)"
  },
  "latestDecision": {
    "available": true,
    "decision": "VERIFY_SUCCESS",
    "confidence": 0.95,
    "rationale": "High confidence SUCCESS evidence surpasses decision threshold 0.800"
  },
  "reservations": [
    {
      "reservationId": "55555555-...",
      "resourceId": "RES_SUCCESS_A1",
      "status": "COMMITTED",
      "createdAt": "2026-10-10T11:40:00.050Z",
      "expiresAt": "2026-10-10T11:45:00.050Z"
    }
  ]
}
```

---

## 6. Demonstration Suite & Scenario Flows

The demonstration suite provides reproducible, single-invocation validation of TAEF's core recovery mechanisms.

### 6.1 Scenario 1: `transient-success`
- **Distributed Failure Simulated:** A transaction enters `RUNNING`, acquires a resource reservation lock, and then transitions to `IN_DOUBT` due to a network partition during coordinator 2PC commit.
- **Evidence Probing:** Evidence source registers with high reliability (`0.95`) reporting participant state `SUCCESS`.
- **Fusion & Decision Evaluation:** Dempster-Shafer fusion produces belief $m(\{\text{SUCCESS}\}) = 0.95, u = 0.05, k = 0$. Decision policy outputs `VERIFY_SUCCESS`.
- **Reconciliation & Final State:** Transaction transitions `IN_DOUBT` $\to$ `VERIFIED_SUCCESS` $\to$ `COMPLETED`. The resource reservation lock transitions `RESERVED` $\to$ `COMMITTED`.
- **Operational Metrics:** `recoveriesAttempted` $+1$, `recoveriesCompleted` $+1$.

### 6.2 Scenario 2: `permanent-failure`
- **Distributed Failure Simulated:** A transaction stalls during participant prepare/commit, leaving the transaction in `IN_DOUBT` and holding resource locks.
- **Evidence Probing:** Downstream payment source reports `FAILED` with high reliability (`0.95`) (e.g., account closed, transaction aborted downstream).
- **Fusion & Decision Evaluation:** Dempster-Shafer fusion yields belief $m(\{\text{FAILED}\}) = 0.95$. Decision policy outputs `VERIFY_FAILURE`.
- **Reconciliation & Final State:** Transaction transitions `IN_DOUBT` $\to$ `VERIFIED_FAILURE` $\to$ `COMPENSATED`. The held resource lock transitions `RESERVED` $\to$ `RELEASED`, preventing lock starvation.
- **Operational Metrics:** `recoveriesAttempted` $+1$, `recoveriesCompensated` $+1$.

### 6.3 Scenario 3: `conflicting-escalation`
- **Distributed Failure Simulated:** A partitioned transaction encounters conflicting node telemetry across network clusters.
- **Evidence Probing:** Two sources report conflicting states: Source A reports `SUCCESS` ($0.50$), Source B reports `FAILED` ($0.50$).
- **Fusion & Decision Evaluation:** Fusion results in high conflict metric $k$, with insufficient belief for either terminal state. Decision evaluates to `WAIT` or below confidence threshold ($0.80$).
- **Retry Backoff & Housekeeping:** The transaction retries with exponential backoff until its retry budget (3 attempts) is exhausted.
- **Terminal Escalation:** On the subsequent recovery cycle housekeeping sweep, `stuckTransactionDetector.escalateExhaustedTransactions()` detects budget exhaustion and transitions the transaction to `MANUAL_ESCALATION`.
- **Operational Metrics:** `recoveriesAttempted` $+1$, `exhaustedTransactionsEscalated` $+1$.

---

## 7. How to Run Demonstrations Locally

### 7.1 Enable Demo Endpoints
In `application.yml` or via environment variable:
```yaml
taef:
  demo:
    enabled: true
```
Or start TAEF with:
```bash
./gradlew :taef-server:bootRun --args='--taef.demo.enabled=true'
```

### 7.2 Trigger Scenarios via cURL

```bash
# 1. Trigger Transient Success Scenario
curl -X POST http://localhost:8080/demo/scenarios/transient-success

# 2. Trigger Permanent Failure Scenario
curl -X POST http://localhost:8080/demo/scenarios/permanent-failure

# 3. Trigger Conflicting Escalation Scenario
curl -X POST http://localhost:8080/demo/scenarios/conflicting-escalation
```

### 7.3 Inspect Operational Telemetry & Audit

```bash
# Inspect Recovery Metrics
curl -s http://localhost:8080/diagnostics/metrics | jq .

# Inspect Worker Health
curl -s http://localhost:8080/diagnostics/worker | jq .

# Inspect Reservation Leases
curl -s http://localhost:8080/diagnostics/leases | jq .

# Inspect Transaction Audit Timeline
curl -s http://localhost:8080/transactions/<TRANSACTION_ID>/audit | jq .
```

---

## 8. 10 Technical Viva Questions & Answers

### Q1: Why did TAEF implement in-memory atomic counters (`RecoveryMetricsRegistry`) rather than persisting recovery cycle executions to a PostgreSQL table?
**Answer:**
Autonomous recovery engines execute frequent background polling cycles (e.g., every 500ms to 5 seconds). Persisting every cycle run and metric increment to a database table creates significant disk I/O, database connection pool exhaustion, table bloat, and vacuuming pressure—the exact conditions that cause transaction coordinators to stall in the first place. Using lock-free in-memory `AtomicLong` counters guarantees sub-microsecond metric updates with zero database overhead. Because operational telemetry is primarily queried for real-time monitoring and alerting, in-memory counters provide the optimal trade-off between performance and visibility.

### Q2: Why are the `/diagnostics/*` REST endpoints strictly read-only, and why do they never trigger a recovery cycle on demand?
**Answer:**
Operational diagnostic endpoints are scraped continuously by automated health checkers, Kubernetes liveness/readiness probes, and Prometheus scrapers. If scraping a diagnostic endpoint triggered recovery sweeps, the scraping traffic could saturate worker threads, induce race conditions, starve CPU resources, or inadvertently bypass the worker's configured batch limits and rate throttling. Strict separation ensures diagnostics can be scraped safely at any frequency without impacting transaction processing.

### Q3: How does TAEF ensure thread safety and consistent reads when `GET /diagnostics/metrics` is invoked concurrently with active recovery worker cycles?
**Answer:**
`RecoveryMetricsRegistry` uses JDK `AtomicLong` variables for cumulative counts and an `AtomicReference` for last-cycle lifecycle state. When `getSnapshot()` is called by `DiagnosticsController`, it reads each atomic variable and instantiates an immutable Java record `RecoveryMetricsSnapshot`. This ensures snapshot creation is lock-free, non-blocking, and never susceptible to data corruption or torn reads, even if worker threads are incrementing counters concurrently.

### Q4: Why does the audit timeline endpoint (`GET /transactions/{id}/audit`) construct its timeline dynamically from existing tables rather than writing to a dedicated `audit_events` table?
**Answer:**
Writing to a dedicated `audit_events` table during recovery would require dual-writes across multiple database transactions or introduce distributed transaction overhead within the recovery engine itself. Furthermore, if an event write failed, it would either rollback the recovery operation or leave the audit log out of sync with actual database truth. By dynamically synthesizing the timeline from authoritative tables (`transactions`, `transaction_events`, `evidence`, and `resource_reservations`), TAEF guarantees that the audit view is an exact, uncompromised representation of database ground truth without requiring schema migrations.

### Q5: How does `TransactionAuditService` resolve timestamps ties when multiple events share the exact same millisecond timestamp?
**Answer:**
In high-throughput databases, multiple events (such as resource reservation creation and transaction state initialization) may share identical millisecond timestamps. `TransactionAuditService` enforces a deterministic multi-tiered sort comparator:
1. Primary: `timestamp` ascending.
2. Secondary: Event type priority ordinal (`STATE_TRANSITION` first, then `EVIDENCE_OBSERVED`, then `RESERVATION_CREATED`).
3. Tertiary: Unique `id` alphanumeric string comparison.
This guarantees strict determinism: repeated queries against identical data produce the exact same chronological sequence.

### Q6: Why does `TransactionAuditService` explicitly label Dempster-Shafer fusion and decision outputs as "derived evaluations" rather than recorded facts?
**Answer:**
In scientific evidence fusion, Dempster-Shafer belief masses and decision thresholds are mathematical functions evaluated over a set of evidence observations. If additional evidence sources are registered or polled at a later time, the re-evaluated fusion result could differ from a decision made earlier during recovery. Clearly labeling the fusion block as `latestFusion` (with explicit metadata documenting the number of evidence items fused) ensures operators understand this is a current evaluation snapshot rather than a historical timestamped commit.

### Q7: Why is the demonstration controller (`DemoController`) feature-gated behind `taef.demo.enabled: false` by default?
**Answer:**
The demo endpoints (`POST /demo/scenarios/*`) create synthetic transactions, allocate mock resource reservations, register artificial evidence sources, and clear evidence registries. Permitting these endpoints in a production environment could allow unauthorized users to trigger synthetic workloads, clear production evidence sources, or distort operational metrics. Spring Boot's `@ConditionalOnProperty(name = "taef.demo.enabled", havingValue = "true")` ensures the controller bean is not even registered in the Spring ApplicationContext unless explicitly toggled on.

### Q8: What occurs during Scenario 3 (`conflicting-escalation`) when evidence sources report contradictory states with equal reliability?
**Answer:**
When Source A reports `SUCCESS` ($0.50$) and Source B reports `FAILED` ($0.50$), Dempster's rule of combination calculates significant conflict metric $k = m_1(\text{SUCCESS}) \times m_2(\text{FAILED}) > 0$. The orthogonal normalization factor $(1 - k)$ redistributes the mass, but neither terminal state achieves the required decision threshold (typically $0.80$ belief). The recovery decision engine produces `WAIT` or `INSUFFICIENT_CONFIDENCE`. Because the transaction remains `IN_DOUBT`, the retry policy increments its attempt counter. Once maximum retry attempts are reached, the recovery cycle's housekeeping sweep escalates the transaction to `MANUAL_ESCALATION` to prevent indefinite blocking of resources.

### Q9: How does resource lease reclamation interact with transaction recovery when a transaction is compensated?
**Answer:**
When a transaction is verified as failed and enters `COMPENSATED`, TAEF executes resource reconciliation (`ResourceReconciliationService`). For all resource reservations linked to that transaction, their status is transitioned from `RESERVED` to `RELEASED`, and their associated resource entities are marked `AVAILABLE`. Furthermore, if an in-doubt transaction is abandoned and its reservation TTL expires before recovery resolves it, the recovery worker's housekeeping cycle automatically reclaims the expired lease, preventing deadlocks in external resource managers.

### Q10: How does TAEF achieve zero-regression verification across 10 distinct development phases?
**Answer:**
TAEF enforces strict architectural layer boundaries and backward compatibility contracts:
1. Core domain logic (`taef-core`) contains pure Java 21 classes with zero framework dependencies (no Spring, no Hibernate, no JPA), completely isolating the Dempster-Shafer math, state machine, and decision rules.
2. Server integration (`taef-server`) tests are automated using Testcontainers with real PostgreSQL 16 instances and Flyway migrations, avoiding in-memory H2 divergence.
3. Every new phase adds incremental test suites without modifying preexisting test assertions or domain contracts, verified by full clean test suite runs totaling over 190 automated tests.
