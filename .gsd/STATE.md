# Project State

## Project Overview
- **Project Name**: TAEF (Trust-Adaptive Evidence Fusion Engine for Distributed Transaction Recovery)
- **Status**: Milestone v1.0 Complete; Starting Milestone v2.0 (E-Commerce Recovery Middleware)
- **Current Milestone**: v2.0 — E-Commerce Transaction-Recovery Application
- **Active Phase**: Phase 12 (Checkout Coordinator & TAEF Middleware Integration)
- **Baseline Test Suite**: 240/240 tests passing (93 `taef-core`, 122 `taef-server`, 25 `taef-simulator`)

## Current Position
- **Phase**: Phase 11 (E-Commerce Domain Foundation & Participant Operations) (completed)
- **Status**: Verified (All 3 plans executed and verified)
- **Plans**:
  - `11-01-PLAN.md` (Wave 1): ✅ Complete (`11-01-SUMMARY.md`)
  - `11-02-PLAN.md` (Wave 1): ✅ Complete (`11-02-SUMMARY.md`)
  - `11-03-PLAN.md` (Wave 2): ✅ Complete (`11-03-SUMMARY.md`)
- **Regression Status**: Zero regressions across 240 automated tests

## Last Session Summary (Phase 11 Execution)
- Wave 1 (Plan 11.1): Authored Flyway migration `V3__ecommerce_schema.sql` (products, orders, order_items tables, initial product seed, inventory invariant documentation block, and TAEF recovery lock resources `PRODUCT_<id>`), created JPA entities `ProductEntity`, `OrderEntity`, `OrderItemEntity`, and `OrderStatus`, implemented `ProductRepository`, `OrderRepository`, `OrderItemRepository`, `ProductService`, and `ProductController` (`GET /api/products`, `GET /api/products/{id}`), added 4 unit tests in `ProductServiceTest` and 3 unit tests in `ProductControllerTest`.
- Wave 1 (Plan 11.2): Extended participant microservice simulators in `taef-simulator` (`PaymentServiceSim`, `InventoryServiceSim`, `OrderServiceSim`) with business endpoints (`POST /payment/charge`, `/inventory/reserve`, `/inventory/release`, `/order/create`), added idempotency guard via `PaymentRecord`, implemented `TIMEOUT_AFTER_COMMIT` ordering invariant, synchronized in-memory stock tracking, added JUnit platform launcher dependency, and added 25 unit tests (`PaymentServiceSimTest`, `InventoryServiceSimTest`, `OrderServiceSimTest`).
- Wave 2 (Plan 11.3): Implemented Testcontainers PostgreSQL 16 integration tests in `EcommerceDomainIT` (5 tests verifying Flyway V3 seeds, order/item cascade persistence with `@EntityGraph`, and REST endpoints), implemented evidence source correlation tests in `EvidenceSourceCorrelationIT` (6 tests verifying HTTP evidence sources correctly mapping participant status responses including `RELEASED -> UNKNOWN`), executed full multi-module regression suite (240/240 tests passing), and authored comprehensive 288-line `docs/PHASE_11_LEARNING.md`.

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
