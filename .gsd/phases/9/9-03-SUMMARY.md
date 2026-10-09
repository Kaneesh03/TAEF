# Plan 9.3: End-to-End Autonomous Pipeline Integration Tests — Summary

## Deliverables
- **Registry Update**: [`EvidenceSourceRegistry.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/evidence/EvidenceSourceRegistry.java)
  - Added thread-safe `clear()` method for test fixture isolation.
- **Service Dependency Wireup**: [`AutonomousRecoveryPipeline.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/engine/AutonomousRecoveryPipeline.java)
  - Annotated constructor with `@Autowired` for deterministic Spring container initialization.
- **Integration Test Suite**: [`RecoveryWorkerIT.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/test/java/com/taef/server/engine/RecoveryWorkerIT.java)
  - 5 comprehensive Testcontainers PostgreSQL tests:
    1. `autonomousRecovery_successFlow_transitionsToCompletedAndCommitsReservations`: Drives stuck `IN_DOUBT` to `VERIFIED_SUCCESS` $\to$ `COMPLETED`, committing reservations and setting resource back to `AVAILABLE`.
    2. `autonomousRecovery_failureFlow_transitionsToCompensatedAndReleasesReservations`: Drives stuck `IN_DOUBT` to `VERIFIED_FAILURE` $\to$ `COMPENSATED`, releasing reservations and setting resource back to `AVAILABLE`.
    3. `autonomousRecovery_inconclusiveRetries_advancesBackoffAndEscalatesOnExhaustion`: Verifies repeated `WAIT` rounds advance `retry_count` (1 $\to$ 2 $\to$ 3) and `next_retry_at`, and final round auto-escalates to `MANUAL_ESCALATION` (`"Retry budget exhausted"`).
    4. `autonomousRecovery_perCandidateErrorIsolation_andIdempotency`: Proves multi-candidate batch processing isolates per-candidate failures, and completed transactions are idempotent across subsequent cycles.
    5. `autonomousRecovery_expiredLeaseReclamation_andBatchSizing`: Validates autonomous housekeeping sweeps expired reservations to `EXPIRED` and resets resource rows to `AVAILABLE`.

## Verification
- `.\gradlew.bat :taef-server:test --tests "com.taef.server.engine.RecoveryWorkerIT"` passed (5/5 tests passing).
- Commit: `99dc1de`
