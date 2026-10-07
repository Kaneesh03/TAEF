# ROADMAP.md — Project Roadmap

> **Current Phase**: Phase 7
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
- [ ] Reservation lease TTL & automated expiration handling (Phase 7)
- [ ] Stuck transaction detection & retry policy with backoff (Phase 8)
- [ ] Background recovery worker & end-to-end autonomous pipeline (Phase 9)
- [ ] Operational observability, diagnostics & demonstration suite (Phase 10)

---

## Phases

### Historical Completed Phases (Phases 0–6.1)
- **Phase 0: State Machine & Infrastructure** — ✅ Complete (StateTransitionValidator, Docker, Gradle multi-module)
- **Phase 1: Transaction Lifecycle** — ✅ Complete (TransactionCoordinator, JPA, REST API, events)
- **Phase 2: Evidence Collection** — ✅ Complete (EvidenceCollector, EvidenceSourceRegistry, Simulators)
- **Phase 3: Evidence Fusion** — ✅ Complete (TrustAdaptiveFusionEngine, trust weighting, recency decay)
- **Phase 4: Decision Engine** — ✅ Complete (ThresholdRecoveryDecisionEngine, confidence thresholds)
- **Phase 5: Recovery Execution** — ✅ Complete (StandardRecoveryOrchestrator, RecoveryExecutionService)
- **Phase 6: Resource Reconciliation** — ✅ Complete (StandardResourceReconciler, ResourceReconciliationService)
- **Phase 6.1: Concurrency Hardening** — ✅ Complete (PostgreSQL row locks, atomic reservation, 146 tests)

---

### Upcoming Phases

### Phase 7: Reservation Lease TTL & Expiration Management
**Status**: ⬜ Not Started  
**Objective**: Introduce active lease expirations (`expires_at`), safe lease renewals, and automatic expiration reclamation so abandoned reservations do not block resources indefinitely.  
**Requirements**: REQ-01, REQ-03  
**Deliverables**:
- Lease duration configuration and expiration computation on `reserve()`
- Safe lease expiration detection and reclamation in `ResourceManager`
- Concurrency-safe lease renewal mechanism
- Unit and integration tests for lease expiration lifecycle

### Phase 8: Stuck Transaction Detection & Retry Policy
**Status**: ⬜ Not Started  
**Objective**: Build a detection engine for `IN_DOUBT` transactions exceeding timeouts, coupled with a configurable retry policy supporting exponential backoff, maximum attempts, and escalation on retry exhaustion.  
**Requirements**: REQ-01, REQ-02, REQ-04  
**Deliverables**:
- Stale transaction query filters with configurable age thresholds
- `RecoveryRetryPolicy` supporting backoff intervals and max attempt caps
- Transition tracking for attempt counts and next eligible retry timestamps
- Comprehensive retry boundary and escalation tests

### Phase 9: Background Recovery Worker & Autonomous Pipeline
**Status**: ⬜ Not Started  
**Objective**: Unify the recovery steps into an autonomous background worker that periodically polls for eligible transactions and executes the complete pipeline without manual HTTP intervention.  
**Requirements**: REQ-01, REQ-05, REQ-06  
**Deliverables**:
- Non-blocking scheduled `RecoveryWorker`
- End-to-end recovery pipeline: Detect → Collect → Fuse → Decide → Execute → Reconcile
- Concurrency control preventing duplicate concurrent worker processing of the same transaction
- Full integration test simulating network partition recovery end-to-end

### Phase 10: Operational Observability & Demonstration Suite
**Status**: ⬜ Not Started  
**Objective**: Provide operational visibility into recovery cycles, diagnostic REST endpoints, and automated scenario runners showcasing edge cases.  
**Requirements**: REQ-01, REQ-07  
**Deliverables**:
- Recovery metrics and diagnostic status endpoints
- Audit history query API for recovery attempts and evidence snapshots
- End-to-end demonstration scenarios (transient failure recovery, permanent failure compensation, escalation)
