# ROADMAP.md — Project Roadmap

> **Current Phase**: Phase 10
> **Milestone**: v1.0 — Production-Ready Autonomous Recovery Lifecycle

## Must-Haves (from SPEC)
- [x] Strict state machine validation & transition engine (Phase 0)
- [x] Transaction lifecycle, persistence & event auditing (Phase 1)
- [x] Multi-source evidence collection & simulation probes (Phase 2)
- [x] Trust-adaptive mathematical evidence fusion (Phase 3)
- [x] Deterministic threshold recovery decision engine (Phase 4)
- [x] Idempotent recovery execution & transaction state progression (Phase 5)
- [x] Local resource reservation & reconciliation foundation (Phase 6)
- [x] Row-level concurrency locking & race-free reservation hardening (Phase 6.1)
- [x] Reservation lease TTL & automated expiration handling (Phase 7)
- [x] Stuck transaction detection & retry policy with backoff (Phase 8)
- [x] Background recovery worker & end-to-end autonomous pipeline (Phase 9)
- [x] Operational observability, diagnostics & demonstration suite (Phase 10)

---

## Phases

### Completed Phases (Phases 0–10) — Milestone v1.0 Complete!
- **Phase 0: State Machine & Infrastructure** — ✅ Complete (StateTransitionValidator, Docker, Gradle multi-module)
- **Phase 1: Transaction Lifecycle** — ✅ Complete (TransactionCoordinator, JPA, REST API, events)
- **Phase 2: Evidence Collection** — ✅ Complete (EvidenceCollector, EvidenceSourceRegistry, Simulators)
- **Phase 3: Evidence Fusion** — ✅ Complete (TrustAdaptiveFusionEngine, trust weighting, recency decay)
- **Phase 4: Decision Engine** — ✅ Complete (ThresholdRecoveryDecisionEngine, confidence thresholds)
- **Phase 5: Recovery Execution** — ✅ Complete (StandardRecoveryOrchestrator, RecoveryExecutionService)
- **Phase 6: Resource Reconciliation** — ✅ Complete (StandardResourceReconciler, ResourceReconciliationService)
- **Phase 6.1: Concurrency Hardening** — ✅ Complete (PostgreSQL row locks, atomic reservation, 146 tests)
- **Phase 7: Reservation Lease TTL & Expiration Management** — ✅ Complete (Lease TTL, opportunistic takeover, renewal, bulk reclamation, 150 tests)
- **Phase 8: Stuck Transaction Detection & Retry Policy** — ✅ Complete (Stuck detection, atomic claiming, exponential backoff, auto escalation, 160 tests)
- **Phase 9: Background Recovery Worker & Autonomous Pipeline** — ✅ Complete (AutonomousRecoveryPipeline, scheduled RecoveryWorker, dual housekeeping, error isolation, 176 tests)
- **Phase 10: Operational Observability & Demonstration Suite** — ✅ Complete (RecoveryMetricsRegistry, Diagnostics REST APIs, Audit timeline, DemonstrationService, 197 tests)

---

## Milestone Summary
- **Milestone v1.0: Production-Ready Autonomous Recovery Lifecycle** — ✅ **100% Complete** (10 Phases, 26 Test Suites, 197 Tests, 0 Regressions)

---

## Milestone v2.0: E-Commerce Transaction-Recovery Application

### Phase 11: E-Commerce Domain Foundation & Participant Operations
**Status**: 📋 Planned (Ready for Execution)  
**Objective**: Establish the e-commerce database schema, domain models, product catalog, and extend participant simulators with realistic business operations and fault injection.  
**Requirements**: REQ-01, REQ-07  
**Deliverables**:
- Flyway migration `V3__ecommerce_schema.sql` (products, orders, order_items tables + initial product seed)
- Domain entities and repositories (`ProductEntity`, `OrderEntity`, `OrderItemEntity` in `taef-server`)
- Extended simulator operations in `taef-simulator` (`POST /payment/charge`, `/inventory/reserve`, `/inventory/release` with fault toggles)
- Read-only catalog API (`GET /api/products`)
- Unit and Testcontainers integration tests verifying data models and simulator operations

### Phase 12: Checkout Coordinator & TAEF Middleware Integration
**Status**: ⬜ Planned  
**Objective**: Build `CheckoutService` and API coordinating cart checkout with TAEF transaction lifecycle, resource reservations, and fault injection.

### Phase 13: End-to-End E-Commerce Recovery Integration Suite
**Status**: ⬜ Planned  
**Objective**: Comprehensive Testcontainers integration tests validating normal checkout, lost-ACK recovery, and decline compensation.

### Phase 14: Interactive E-Commerce & Recovery Dashboard Frontend
**Status**: ⬜ Planned  
**Objective**: Modern web interface showcasing storefront shopping, chaos injection toggles, and live recovery audit timeline visualization.
