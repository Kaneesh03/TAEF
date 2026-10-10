# REQUIREMENTS.md — System Requirements

## Traceability Matrix

| ID | Requirement | Source | Status |
|---|---|---|---|
| **REQ-01** | Zero-regression baseline: All existing Phase 0–6.1 tests (146 tests) must remain passing throughout future implementations. | SPEC Goal 1 | Implemented |
| **REQ-02** | Transaction Stuck / Abandoned Detection: Query service identifies transactions lingering in `IN_DOUBT` beyond a configurable age threshold. | SPEC Goal 2 | Implemented |
| **REQ-03** | Reservation Lease TTL Management: Resource reservations enforce active expiration (`expires_at`), with safe reaping / reclamation of expired leases. | SPEC Goal 2 | Implemented |
| **REQ-04** | Recovery Retry & Backoff Policy: Configurable retry schedule with exponential backoff, maximum attempt limits, and terminal escalation upon retry exhaustion. | SPEC Goal 2 | Implemented |
| **REQ-05** | Background Recovery Worker: Non-blocking scheduled processor executing the end-to-end recovery pipeline for eligible in-doubt transactions. | SPEC Goal 2 | Implemented |
| **REQ-06** | End-to-End Autonomous Pipeline: Unified integration of Detection → Evidence Collection → Fusion → Decision → Execution → Reconciliation. | SPEC Goal 2 | Implemented |
| **REQ-07** | Operational Audit & Diagnostics: Structured event logging and queryable diagnostic endpoints reporting recovery worker health, active leases, and attempt history. | SPEC Goal 4 | Implemented |
