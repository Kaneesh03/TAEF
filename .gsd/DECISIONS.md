# DECISIONS.md — Architecture Decision Record (ADR) Log

# ADR Index
- [ADR-001: Historical Preservation of Phases 0–6.1](#adr-001-historical-preservation-of-phases-061)
- [ADR-002: Autonomous Recovery Lifecycle Architecture (Phases 7–10)](#adr-002-autonomous-recovery-lifecycle-architecture-phases-710)
- [ADR-003: Operational Observability, Diagnostics, and Demonstration Suite (Phase 10)](#adr-003-operational-observability-diagnostics-and-demonstration-suite-phase-10)

---

## ADR-001: Historical Preservation of Phases 0–6.1
- **Status**: Accepted
- **Date**: 2026-10-07
- **Context**: Phases 0 through 6.1 implement foundational capabilities: deterministic state machines, evidence collection, trust-adaptive fusion, threshold decision engines, recovery execution, and PostgreSQL row-level concurrency-safe resource reconciliation with 146 passing tests.
- **Decision**: Treat Phases 0–6.1 as frozen historical baseline. Preserve backward compatibility, existing REST contracts, and existing test suites without rewrites.
- **Consequences**: Future phases build on top of existing abstractions (`TransactionCoordinator`, `EvidenceCollector`, `ResourceManager`, `ResourceReconciler`) without introducing breaking changes.

---

## ADR-002: Autonomous Recovery Lifecycle Architecture (Phases 7–10)
- **Status**: Accepted
- **Date**: 2026-10-07
- **Context**: Current recovery orchestration requires explicit REST triggers. A production-like recovery engine must handle reservation lease timeouts, automatically detect stuck transactions, and autonomously execute recovery pipelines with controlled retries.
- **Decision**: Implement a modular recovery lifecycle using lightweight background workers and PostgreSQL-backed lease/retry metadata. Explicitly avoid external message brokers (Kafka/RabbitMQ) or distributed caches (Redis) to keep TAEF lightweight, self-contained, and deterministic.
- **Consequences**: System remains purely Java/Spring Boot + PostgreSQL, easy to test with Testcontainers, and demonstrable without external cluster dependencies.

---

## Phase 7 Decisions — Reservation Lease TTL & Expiration Management

**Date:** 2026-10-07

### Scope
- Add `EXPIRED` to `ReservationStatus` enum in `taef-core` alongside `RESERVED`, `COMMITTED`, `RELEASED`.
- Status transitions:
  - `RESERVED → COMMITTED`: Successful reconciliation.
  - `RESERVED → RELEASED`: Intentional/graceful release.
  - `RESERVED → EXPIRED`: Lease TTL expired.
- Backward compatibility: Retain `void reserve(String resourceId, String transactionId)` defaulting to a configurable TTL (e.g. 60 seconds). Overload with `reserve(String resourceId, String transactionId, Duration ttl)`.
- Lease renewal: Provide `boolean renewLease(String resourceId, String transactionId, Duration additionalTtl)` allowing active recovery operations to extend leases safely.

### Approach
- **Chose**: Option A (Active Bulk Reclamation + Opportunistic Lazy Takeover).
  - Active: `int reclaimExpired()` / `reclaimExpiredReservations()` bulk-marks expired `RESERVED` reservations as `EXPIRED` and resets resource rows to `AVAILABLE`.
  - Lazy takeover: `reserve()` inspects expired `RESERVED` resources and atomically transitions the old reservation to `EXPIRED` while granting the reservation to the new transaction.
- **Reason**: Clean auditability, avoids zombie locks without requiring a dedicated background worker to be immediately active, and provides proactive resource recycling.

### Constraints & Concurrency Safety
- Preserve all Phase 6.1 concurrency guarantees. Expiration, renewal, commit, release, and new reservation must be concurrency-safe with PostgreSQL row-level locks and atomic conditional updates under `READ_COMMITTED`.
- A lease must not be renewed after it has already expired or been reclaimed.
- Keep `taef-core` framework-independent.
- Zero changes to transaction state machines, fusion math, or recovery decision policy.

---

## Phase 8 Decisions — Stuck Transaction Detection & Retry Policy

**Date:** 2026-10-08

### Scope
- **Stuck Eligibility**: Strictly `IN_DOUBT` transactions only. `RECOVERY_REQUIRED` transactions are excluded from Phase 8 stuck detection.
- **Stuck Definition**: A transaction is stuck when `current_state = 'IN_DOUBT'`, `updated_at < (now - stuckThreshold)` (default 30s), and `(next_retry_at IS NULL OR next_retry_at <= now())`.
- **Exhaustion Behavior**: Option 1 chosen. When `retry_count >= maxAttempts`, automatically transition `IN_DOUBT -> MANUAL_ESCALATION` with reason `"Retry budget exhausted"`.
- **Phase Boundary**: Phase 8 provides detection, query, retry-policy, and safe claiming primitives only. No continuous background polling worker in Phase 8 (deferred to Phase 9).

### Approach & Architecture
- **Retry Metadata Storage**: Option A chosen.
  - Flyway migration `V2__add_retry_metadata.sql` adds:
    - `retry_count INT NOT NULL DEFAULT 0`
    - `next_retry_at TIMESTAMP`
    to the `transactions` table.
  - `TransactionEntity` updated to map these fields.
- **Retry Policy (`taef-core`)**:
  - Pure Java interface `RecoveryRetryPolicy` with deterministic `ExponentialBackoffRetryPolicy` implementation.
  - Configuration defaults:
    - `maxAttempts = 3`
    - `initialBackoff = Duration.ofSeconds(2)`
    - `backoffMultiplier = 2.0`
    - `maxBackoff = Duration.ofSeconds(30)`
  - Jitter: Disabled initially. Backoff calculations remain strictly deterministic for testability and explainability.
  - Semantics: `retry_count` represents retry attempts already scheduled or executed. Explicit boundary checks prevent off-by-one errors.
- **Concurrency & Claiming Safety**:
  - Safe candidate claiming: Concurrent workers must not be able to claim the same retry candidate twice.
  - Implement atomic conditional update / claim query (e.g., advancing `next_retry_at` or atomic lock under PostgreSQL `READ_COMMITTED`) so exactly one caller can claim an eligible transaction.

### Invariants & Constraints
- Pure Java in `taef-core`: Zero framework/Spring dependencies.
- Zero modifications to Phase 3 fusion math, Phase 4 decision policy, Phase 5 orchestrator, Phase 6 reconciliation, or Phase 7 lease lifecycle.
- Zero regressions: Preserve 150/150 passing test baseline; all new Phase 8 tests add to this suite.

---

## Phase 9 Decisions — Background Recovery Worker & Autonomous Pipeline

**Date:** 2026-10-09

### Scope & Architecture
- **Pipeline Architecture (Option A)**:
  - Create a dedicated `AutonomousRecoveryPipeline` service orchestrating the recovery stages in order:
    1. Collect fresh evidence (`EvidenceCollector.collect(txId)`)
    2. Fuse evidence (`EvidenceFusionService.fuseTransactionEvidence(txId)`)
    3. Evaluate recovery decision (`RecoveryDecisionService.evaluateRecoveryDecision(txId)`)
    4. Execute recovery decision (`RecoveryExecutionService.executeRecovery(txId)`)
    5. Reconcile resources (`ResourceReconciliationService.reconcile(txId)`) when the decision outcome is terminal or applicable (`VERIFIED_SUCCESS` -> `COMPLETED`, `VERIFIED_FAILURE` -> `COMPENSATED`).
  - `RecoveryWorker` focuses strictly on scheduling, candidate discovery, bounded batch claiming, housekeeping, and error isolation without duplicating pipeline execution logic.
- **Scheduling & Control**:
  - Use Spring `@Scheduled` with configurable interval `taef.recovery.worker.interval` (default `5s`).
  - Add feature toggle `taef.recovery.worker.enabled` (default `false` in base/test configuration, `true` in demo/production configuration).
  - Provide a public synchronous method `int runRecoveryCycle()` on `RecoveryWorker` for deterministic integration testing and manual invocation.
- **Batch Sizing & Claiming Safety**:
  - Configurable `taef.recovery.worker.batch-size` (default `10`).
  - Worker only claims candidates up to the batch limit immediately before pipeline execution, avoiding claiming candidates that cannot be processed in the current cycle.
  - Zero double-increment of `retry_count`: claiming atomically advances backoff and increments attempt count via PostgreSQL conditional update under `READ_COMMITTED`.
- **Housekeeping in Every Cycle**:
  - Each cycle executes two housekeeping tasks in addition to candidate processing:
    1. Retry-exhaustion escalation: `StuckTransactionDetector.escalateExhaustedTransactions()`
    2. Expired-lease reclamation: `ResourceManager.reclaimExpired()`
  - Housekeeping tasks and candidate processing are isolated with independent try-catch blocks so a failure in one does not abort the other.
- **Database & Transaction Boundaries**:
  - Do NOT hold an open database transaction across the full autonomous pipeline or external evidence HTTP calls.
  - `AutonomousRecoveryPipeline.processTransaction()` is non-transactional; each stage (`collect`, `executeRecovery`, `reconcile`) manages its own granular `@Transactional` scope.
- **Per-Transaction Exception Isolation**:
  - Worker catches and logs unexpected errors per candidate with transaction ID and stage context.
  - Processing proceeds to subsequent candidates. Failed attempts do not falsely alter terminal status and leave the transaction eligible for retry after backoff expires.
- **End-to-End Test Suite**:
  - Testcontainers-backed integration tests covering:
    1. Autonomous success (`IN_DOUBT` -> `VERIFIED_SUCCESS` -> reservations committed -> `COMPLETED`).
    2. Autonomous failure (`IN_DOUBT` -> `VERIFIED_FAILURE` -> reservations released -> `COMPENSATED`).
    3. Inconclusive retries respecting backoff and max attempts, culminating in `MANUAL_ESCALATION`.
    4. Per-transaction error isolation and idempotency across repeated cycles.
    5. Disabled worker toggle, batch-size enforcement, and autonomous expired-lease reclamation.
- **Preservation & Invariants**:
  - Pure Java in `taef-core`: zero framework dependencies.
  - Zero modifications to Phase 3 fusion math, Phase 4 decision policies, Phase 5 orchestrator, Phase 6 reconciliation, or Phase 7 lease rules.
  - Preserve all 160 passing tests across all modules.
  - Generate comprehensive phase learning document `docs/PHASE_9_LEARNING.md`.

---

## ADR-003: Operational Observability, Diagnostics, and Demonstration Suite (Phase 10)
- **Status**: Accepted
- **Date**: 2026-10-10
- **Context**: Autonomous background recovery must be observable by operators and SREs. Traditional distributed systems introduce heavyweight external infrastructure (Prometheus, Grafana, OpenTelemetry, Redis) that creates complex runtime dependencies and violates TAEF's lightweight middleware invariants. In addition, end-to-end recovery scenarios need deterministic demonstration and verification across transient success, permanent failure compensation, and ambiguous conflict escalation.
- **Decision**: 
  1. Implement a thread-safe, in-memory `RecoveryMetricsRegistry` alongside native read-only REST diagnostic endpoints (`/diagnostics/worker`, `/diagnostics/metrics`, `/diagnostics/leases`).
  2. Implement a consolidated audit timeline endpoint (`GET /transactions/{id}/audit`) reusing existing PostgreSQL records (`transactions`, `transaction_events`, `evidence`, `resource_reservations`) without adding a new Flyway migration or schema changes. Compute latest fusion belief and decision snapshots on-the-fly deterministically from persisted evidence observations.
  3. Implement an interactive demonstration controller (`POST /demo/scenarios/{scenarioName}`) gated behind `taef.demo.enabled: false` (default disabled), backed by comprehensive Testcontainers integration tests (`DemonstrationScenarioIT`).
- **Consequences**: TAEF achieves complete operational observability and diagnostic queryability with zero external infrastructure, zero database schema bloat, zero secret leaks, and full backward compatibility.

---

## Phase 10 Decisions — Operational Observability & Demonstration Suite

**Date:** 2026-10-10

### 1. Metrics Architecture (Option A)
- **Thread-safe in-memory `RecoveryMetricsRegistry`**:
  - Track atomic counters for:
    - `recoveriesAttempted`: Count of candidates whose processing was initiated in a recovery cycle.
    - `recoveriesCompleted`: Count of transactions successfully transitioned to `COMPLETED` (commit + reservations committed).
    - `recoveriesCompensated`: Count of transactions successfully transitioned to `COMPENSATED` (abort + reservations released/cancelled).
    - `recoveriesEscalated`: Count of transactions transitioned to `MANUAL_ESCALATION` (due to decision policy or retry exhaustion).
    - `retriesScheduled`: Count of candidate retry claims granted.
    - `expiredLeasesReclaimed`: Exact count of expired reservations actually reclaimed and returned to `AVAILABLE` in housekeeping.
    - `exhaustedTransactionsEscalated`: Exact count of retry-exhausted transactions transitioned to `MANUAL_ESCALATION` in housekeeping.
    - `lastCycleTimestamp`: Instant when the last recovery cycle finished.
    - `lastSuccessfulCycleTimestamp`: Instant when the last fully successful recovery cycle finished.
    - `lastCycleDurationMs`: Execution duration of the last recovery cycle in milliseconds.
    - `lastCycleStatus`: `SUCCESS`, `PARTIAL_FAILURE`, or `FAILURE`.
    - `lastCycleCandidatesCount`: Number of candidates claimed in the last cycle.
    - `lastCycleSuccessCount`: Number of candidates successfully resolved in the last cycle.
    - `lastCycleFailureCount`: Number of candidates that failed in the last cycle.
  - Distinguish fully successful worker cycles from partially failed cycles.
  - Document that counters reset on application restart. No `recovery_cycles` table or external metric infrastructure.

### 2. Diagnostics Endpoints (Read-Only)
- `GET /diagnostics/worker`:
  - Reports worker configuration (`enabled`, `interval`, `batchSize`) and last cycle execution summary (`status`, `timestamp`, `durationMs`, `candidatesCount`, `successCount`, `failureCount`).
- `GET /diagnostics/metrics`:
  - Returns a consistent snapshot of cumulative recovery, retry, escalation, and reconciliation counters.
- `GET /diagnostics/leases`:
  - Returns current reservation statistics grouped by status (`RESERVED`, `COMMITTED`, `RELEASED`, `EXPIRED`, `CANCELLED`) and active lease counts.
- **Safety**: Endpoints are strictly read-only and never trigger recovery cycles. No secrets or sensitive configuration values exposed.

### 3. Consolidated Audit Timeline (`GET /transactions/{id}/audit`)
- **Zero Schema Change**: Reuses existing PostgreSQL records (`transactions`, `transaction_events`, `evidence`, `resource_reservations`).
- **Response Structure**:
  - `transaction`: Core header (`transactionId`, `orderId`, `status`, `retryCount`, `createdAt`, `updatedAt`).
  - `timeline`: Chronological array of audit entries ordered by timestamp with deterministic tie-breakers:
    - `TRANSACTION_CREATED`
    - `RESOURCE_RESERVED`
    - `EVIDENCE_OBSERVED`
    - `STATE_TRANSITION`
  - `latestFusion`: Deterministic fusion belief distribution ($Bel(\text{COMMIT})$, $Bel(\text{ABORT})$, $m(\Theta)$, etc.) calculated from persisted `EvidenceEntity` rows. Clearly labeled as a derived result from recorded evidence.
  - `latestDecision`: Deterministic recovery decision type, confidence score, and rationale evaluated from the fusion result.
  - `reservations`: Current list of associated resource reservations with resource ID, status, and lease timestamps.
- Returns 404 for non-existent transactions. Explicitly represents missing fusion/decision results when no evidence exists rather than fabricating data.

### 4. Demonstration Suite & Demo API
- **Interactive Demo Controller (`POST /demo/scenarios/{scenarioName}`)**:
  - Gated behind `taef.demo.enabled: false` (default disabled; enabled only in local development or demo integration test configurations).
  - Supported scenario names:
    1. `transient-success`: Seeds in-doubt transaction with reserved resource, simulates participant recovery with unanimous commit evidence, runs autonomous pipeline, verifies state `COMPLETED` and reservation `COMMITTED`.
    2. `permanent-failure`: Seeds in-doubt transaction with reserved resource, simulates participant recovery with unanimous abort evidence, runs autonomous pipeline, verifies state `COMPENSATED` and reservation `RELEASED`/resource `AVAILABLE`.
    3. `conflicting-escalation`: Seeds in-doubt transaction with conflicting or insufficient evidence, runs autonomous pipeline, verifies backoff, retries, and escalation to `MANUAL_ESCALATION`.
  - Reuses the existing `AutonomousRecoveryPipeline`, `RecoveryWorker`, and `EvidenceSourceRegistry` without duplicating business logic or exposing arbitrary state-transition controls.
- **Automated Test Suite**:
  - Testcontainers-backed integration test suite (`DemonstrationScenarioIT`, `DiagnosticsEndpointIT`, `TransactionAuditEndpointIT`) validating all 3 scenarios, metrics tracking, audit timeline ordering, and feature toggle security.

### 5. Architectural Invariants & Constraints
- Pure Java in `taef-core`: Zero framework dependencies.
- Zero modifications to Phase 3 fusion math, Phase 4 decision policies, Phase 5 orchestrator, Phase 6 reconciliation, Phase 7 lease rules, or Phase 8 retry policies.
- Preserve 100% of existing 176 tests.
- Comprehensive learning guide authored in `docs/PHASE_10_LEARNING.md`.

---

## ADR-004: E-Commerce Transaction-Recovery Middleware Extension (Phases 11–14)
- **Status**: Accepted
- **Date**: 2026-10-19
- **Context**: Milestone v1.0 delivered a production-ready, autonomous recovery lifecycle engine. To demonstrate TAEF solving real-world distributed transaction recovery, TAEF is being extended into an e-commerce application where it acts as recovery middleware during distributed cart checkout.
- **Decision**: 
  1. Embed the e-commerce domain directly in `taef-server` (package `com.taef.server.ecommerce`) rather than creating a separate Gradle subproject. This preserves the single Spring Boot application context, unified Flyway migration chain (`V3__ecommerce_schema.sql`), and Testcontainers test setup.
  2. Extend `taef-simulator` controllers with operational business endpoints (`POST /payment/charge`, `/inventory/reserve`, `/inventory/release`) alongside existing `GET/PUT /status` endpoints to enable realistic fault injection (network timeouts, payment declines, out-of-stock).
  3. Correlate e-commerce inventory reservations directly with TAEF's `resource_reservations` and `resources` tables using the naming convention `resource_id = 'PRODUCT_' + productId`. This reuses TAEF's proven row-level lock concurrency, lease TTL expiration, and automated reconciliation without duplicate tables or code.
  4. Seed 3–5 realistic e-commerce products with initial stock via Flyway migration `V3`.
- **Consequences**: TAEF core remains 100% framework-independent. All 197 existing tests are preserved with zero modifications to fusion math or state machine logic.

---

## Phase 11 Decisions — E-Commerce Domain Foundation & Participant Operations

**Date:** 2026-10-19

### 1. Scope
- Add Flyway migration `V3__ecommerce_schema.sql` defining `products`, `orders`, and `order_items` tables with initial product seeds.
- Implement domain entities and JPA repositories in `taef-server`:
  - `ProductEntity`, `OrderEntity`, `OrderItemEntity`
  - `ProductRepository`, `OrderRepository`, `OrderItemRepository`
- Extend `taef-simulator`:
  - Add `POST /payment/charge` supporting amount, transactionId, and fault simulation flags (`NONE`, `TIMEOUT_AFTER_COMMIT`, `DECLINED`).
  - Add `POST /inventory/reserve` and `POST /inventory/release` tracking simulated inventory stock and reservation status.
  - Preserve existing `GET /{service}/{id}/status` and `PUT /{service}/{id}/status` contracts for full backward compatibility with Phase 0–10 tests.
- Expose read-only catalog endpoint `GET /api/products` to fetch available products.

### 2. Approach
- **Direct Package Embedding**: Keep e-commerce code inside `taef-server` under `com.taef.server.ecommerce` to prevent subproject explosion.
- **Resource Naming Invariant**: Prefix product stock reservation IDs as `PRODUCT_<productId>`.
- **Preservation**: Preserve `V1__init.sql` and `V2__add_retry_metadata.sql` completely intact.

### 3. Constraints & Validation
- Keep `taef-core` framework-independent (no Spring/JPA dependencies).
- Preserve 197/197 passing tests across all modules.
- Add unit and integration tests validating product retrieval, order persistence, and simulator business operations.




