# DECISIONS.md — Architecture Decision Record (ADR) Log

# ADR Index
- [ADR-001: Historical Preservation of Phases 0–6.1](#adr-001-historical-preservation-of-phases-061)
- [ADR-002: Autonomous Recovery Lifecycle Architecture (Phases 7–10)](#adr-002-autonomous-recovery-lifecycle-architecture-phases-710)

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
