# Project State

## Project Overview
- **Project Name**: TAEF (Trust-Adaptive Evidence Fusion Engine for Distributed Transaction Recovery)
- **Status**: Milestone v1.0 Complete; Starting Milestone v2.0 (E-Commerce Recovery Middleware)
- **Current Milestone**: v2.0 — E-Commerce Transaction-Recovery Application
- **Active Phase**: Phase 11 (E-Commerce Domain Foundation & Participant Operations)
- **Baseline Test Suite**: 197/197 tests passing (93 `taef-core`, 104 `taef-server`, 0 `taef-simulator`)

## Current Position
- **Phase**: Phase 11 (E-Commerce Domain Foundation & Participant Operations)
- **Status**: Planned (Ready for `/execute 11`)
- **Plans**:
  - `11-01-PLAN.md` (Wave 1): Database Schema (`V3__ecommerce_schema.sql`), JPA Domain Entities, Repositories, and Catalog API (`GET /api/products`)
  - `11-02-PLAN.md` (Wave 1): Participant Simulator Extensions (`POST /payment/charge`, `/inventory/reserve`, `/order/create`) & Fault Toggles
  - `11-03-PLAN.md` (Wave 2): Testcontainers Integration Testing & Full Regression Verification
- **Regression Status**: Zero regressions across 197 automated tests

## Milestone v1.0 Achievements
1. **Mathematical Evidence Fusion Core (`taef-core`)**: Pure Java 21 implementation of Dempster-Shafer theory of evidence, belief functions, uncertainty modeling, recency decay, and conflict resolution.
2. **Deterministic State Machine & Recovery Decision Engine**: Strict 7-state transactional progression (`INITIAL`, `RUNNING`, `IN_DOUBT`, `VERIFIED_SUCCESS`, `VERIFIED_FAILURE`, `COMPLETED`, `COMPENSATED`, `MANUAL_ESCALATION`) with configurable belief/confidence thresholds.
3. **Robust Resource Reservation & Row-Lock Concurrency**: Pessimistic PostgreSQL row locks (`SELECT ... FOR UPDATE`), atomic resource claiming, and zero-race conditions under concurrent workers.
4. **Active Lease TTL Management & Housekeeping**: Expiration timestamps (`expires_at`), opportunistic takeover of expired reservations, lease renewal, and bulk expiration reclamation.
5. **Stuck Transaction Detection & Exponential Backoff**: Concurrency-safe atomic candidate claiming (`claimForRecovery`), exponential backoff retry scheduling, and automatic escalation to `MANUAL_ESCALATION` upon retry exhaustion.
6. **Autonomous Recovery Worker Daemon**: Non-blocking background worker (`RecoveryWorker`) with scheduled sweeps, dual housekeeping, per-candidate error isolation, and end-to-end recovery pipeline orchestration.
7. **Enterprise Operational Observability**: Lock-free thread-safe in-memory metric registry (`RecoveryMetricsRegistry`), read-only native REST diagnostics (`/diagnostics/worker`, `/diagnostics/metrics`, `/diagnostics/leases`), and unified audit timeline (`/transactions/{id}/audit`).
8. **Automated Demonstration Suite**: Feature-gated scenario runner (`POST /demo/scenarios/{scenarioName}`) validating transient success, permanent failure, and conflicting evidence escalation.

## Last Session Summary (Phase 10 Execution)
- Wave 1 (Plan 10.1): Implemented `RecoveryMetricsRegistry`, wired counters into `RecoveryWorker`, updated `ResourceReservationRepository` with count methods, implemented `DiagnosticsController` (`/diagnostics/worker`, `/metrics`, `/leases`), added 7 unit tests in `RecoveryMetricsRegistryTest` and 3 unit tests in `DiagnosticsControllerTest`.
- Wave 2 (Plan 10.2): Implemented `TransactionAuditService` synthesizing chronological timeline with deterministic tie-breaker sorting and on-the-fly fusion/decision evaluation, implemented `TransactionAuditController` (`/transactions/{id}/audit`), added 4 unit tests in `TransactionAuditServiceTest` and 2 unit tests in `TransactionAuditControllerTest`.
- Wave 3 (Plan 10.3): Implemented `DemonstrationService` executing 3 canonical scenarios (`transient-success`, `permanent-failure`, `conflicting-escalation`), implemented gated `DemoController` (`taef.demo.enabled: false`), added 5 Testcontainers PostgreSQL 16 integration tests in `DemonstrationScenarioIT`.
- Wave 4 (Plan 10.4): Executed clean multi-module regression suite (`gradlew clean test` -> 197/197 passing), marked `REQ-07` as `Implemented` in `REQUIREMENTS.md`, authored comprehensive `docs/PHASE_10_LEARNING.md` and `.gsd/phases/10/VERIFICATION.md`, finalized roadmap and state for Milestone v1.0.
