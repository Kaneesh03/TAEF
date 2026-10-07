# SPEC.md — Project Specification

> **Status**: `FINALIZED`

## Vision
TAEF (Trust-Adaptive Evidence Fusion Engine for Distributed Transaction Recovery) is a domain-agnostic Java backend middleware and framework for safely, deterministically, and autonomously resolving ambiguous distributed transactions in microservice architectures by combining trust-weighted evidence collection, mathematical evidence fusion, deterministic confidence-threshold decision engines, idempotent recovery execution, and concurrency-safe resource reconciliation.

## Goals
1. **Preserve Architectural Invariants**: Maintain the completed Phase 0–6.1 foundation (146 passing tests), zero framework contamination in `taef-core`, strict state-transition safety, and atomic PostgreSQL row-level reservation exclusivity.
2. **Autonomous Recovery Lifecycle (Phase 7+)**: Implement proactive detection of stuck/abandoned in-doubt transactions, background recovery workers with controlled retries and exponential backoff, and reservation lease TTL expiration reaping.
3. **Domain Agnosticism**: Keep all evidence fusion, decision-making, and resource reconciliation completely generic and independent of specific business domains (Payment, Order, and Inventory remain external simulation participants).
4. **Operational Observability**: Provide structured tracing, transaction event logging, and status visibility into in-flight recoveries, decision rationale, and reconciliation metrics without external heavyweight infrastructure.

## Non-Goals (Out of Scope)
- **Heavyweight Distributed Infrastructure**: No Kafka, RabbitMQ, Redis, Kubernetes, Zookeeper, or etcd dependencies.
- **Black-Box AI / Machine Learning**: No probabilistic LLMs, black-box neural networks, or non-deterministic ML in core decision logic; all decisions remain mathematically transparent and deterministic.
- **Rewriting Historical Phases**: No refactoring or redesigning of Phases 0–6.1 core fusion mathematics, state transition rules, or REST contracts.
- **Distributed Coordination Protocols**: No implementation of Paxos, Raft, or full distributed 2PC replacements; focus remains on evidence-driven recovery of in-doubt states.

## Users
- **Backend & Distributed Systems Engineers**: Integrating TAEF as a library or sidecar to recover transactions when downstream participant calls time out.
- **System Operators & SREs**: Monitoring stuck transactions, inspecting evidence fusion logs, and handling manual escalation flags.

## Constraints
- **Runtime**: Java 21+ LTS, Spring Boot 3.3.x on `taef-server`, pure Java (zero framework dependencies) on `taef-core`.
- **Database**: PostgreSQL 16 using Flyway migrations, Spring Data JPA, and atomic row-level SQL operations under `READ_COMMITTED` isolation.
- **Testing**: Deterministic integration tests using Testcontainers PostgreSQL and JUnit 5; 100% preservation of the existing 146-test baseline.
- **Concurrency & Idempotency**: All recovery execution, reservation acquisition, and reconciliation operations must remain safe under concurrent multi-threaded access.

## Success Criteria
- [ ] Existing 146 tests across `taef-core`, `taef-server`, and `taef-simulator` continue to pass without regression.
- [ ] In-doubt transactions are automatically discovered and processed by a background recovery worker using configurable retry policies and backoff.
- [ ] Expired resource reservations are safely reclaimed or flagged via lease TTL management without race conditions.
- [ ] Recovery pipeline seamlessly connects: Detection → Evidence Collection → Fusion → Decision → Execution → Reconciliation.
- [ ] System handles transient downstream failures, network timeouts, and partial reconciliation gracefully with explainable audit trails.
