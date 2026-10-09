# TAEF Phase 6.1 — Concurrency & Reservation Safety Audit Report

**Date**: 2026-10-07  
**Status**: PASSED (146/146 tests passing, 0 failures, 0 skipped)  
**Scope**: Concurrency hardening of local resource reservation and reconciliation retry

---

## 1. Before vs. After Concurrency Behavior

| Dimension | Phase 6 (Before) | Phase 6.1 (After) |
|---|---|---|
| **Resource Creation (TOCTOU)** | `findById()` followed by `save()`: Vulnerable to race conditions where concurrent inserts caused `PSQLException: duplicate key (resources_pkey)` and aborted the PostgreSQL transaction block (`25P02`). | Native `INSERT ... ON CONFLICT (resource_id) DO NOTHING`: Handled at PostgreSQL engine level; no duplicate key errors or aborted transaction blocks. |
| **Resource Exclusivity** | No exclusivity: Two different transactions could concurrently reserve the same physical resource. `resources.status` was never updated to `'RESERVED'`. | Atomic conditional `UPDATE resources SET status = 'RESERVED' WHERE resource_id = ? AND status = 'AVAILABLE'`: Acquired row-level write lock under `READ_COMMITTED`. Exactly one transaction succeeds; concurrent attempts return 0 rows updated and fail deterministically. |
| **Idempotency** | Partial: Looked up existing reservation, but did not handle concurrent duplicate calls safely. | Full idempotency: Checks existing reservation for `(resourceId, transactionId)`; returns early if already reserved; guards in `commit()` and `release()` prevent re-transitioning terminal states. |
| **Reconciliation Retries** | Inefficient: Re-processed all reservations for a transaction regardless of whether they were already `COMMITTED` or `RELEASED`. | Optimized: Filters using `findByTransactionIdAndStatus(uuid, "RESERVED")`, only attempting reconciliation on unresolved reservations. |

---

## 2. Exact Files Changed

### Production Sources
1. [`ResourceRepository.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/persistence/ResourceRepository.java):
   - Added `insertIfAbsent(resourceId)` via native `INSERT ... ON CONFLICT DO NOTHING`.
   - Added `lockAndReserve(resourceId)` via native `UPDATE resources SET status = 'RESERVED' WHERE resource_id = :resourceId AND status = 'AVAILABLE'`.
   - Added `updateStatus(resourceId, status)` via native `UPDATE resources SET status = :status WHERE resource_id = :resourceId`.
2. [`ResourceReservationRepository.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/persistence/ResourceReservationRepository.java):
   - Added `findByTransactionIdAndStatus(UUID transactionId, String status)`.
3. [`ResourceManagerImpl.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/resource/ResourceManagerImpl.java):
   - Eliminated `saveAndFlush` TOCTOU check.
   - Enforced atomic reservation acquisition with row-level locking.
   - Guarded against duplicate reservations and re-processing of terminal states.
4. [`ResourceReconciliationService.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/engine/ResourceReconciliationService.java):
   - Fetches only `RESERVED` reservations for active reconciliation, skipping already `COMMITTED` or `RELEASED` resources.

### Test Sources
1. [`ResourceManagerImplIT.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/test/java/com/taef/server/resource/ResourceManagerImplIT.java) *(New)*:
   - True multi-threaded concurrent integration test with `ExecutorService` and `CountDownLatch` proving exclusivity (1 succeeds, 1 fails).
   - Idempotency tests for duplicate reservation attempts by the same transaction.
   - Pre-existing available resource reservation verification.
   - Conflict verification when resource already reserved by another transaction.
   - Full lifecycle verification for commit and release transitioning resource back to `AVAILABLE`.
2. [`ResourceReconciliationEndpointIT.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/test/java/com/taef/server/controller/ResourceReconciliationEndpointIT.java):
   - Added test `testReconciliationRetryProcessesOnlyReserved` verifying partial retry skips committed resources.
3. [`EvidenceFusionEndpointIT.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/test/java/com/taef/server/controller/EvidenceFusionEndpointIT.java), [`RecoveryDecisionEndpointIT.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/test/java/com/taef/server/controller/RecoveryDecisionEndpointIT.java), [`RecoveryExecutionEndpointIT.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/test/java/com/taef/server/controller/RecoveryExecutionEndpointIT.java):
   - Added `@BeforeEach` cleanup for reservation tables to maintain test isolation in shared Testcontainers PostgreSQL environment.

---

## 3. Exact Database Mechanism

### 1. `INSERT INTO resources ... ON CONFLICT (resource_id) DO NOTHING`
- Native PostgreSQL upsert.
- Prevents race conditions during initial resource registration without raising unique key constraint violations that abort transactions.

### 2. `UPDATE resources SET status = 'RESERVED' WHERE resource_id = :resourceId AND status = 'AVAILABLE'`
- Native PostgreSQL row-level lock under `READ_COMMITTED` isolation.
- Ensures atomic test-and-set: row is read, locked, and evaluated against the predicate in a single statement.
- When two transactions race, the second transaction is blocked until the first finishes; upon unblocking, it re-evaluates the `WHERE` condition against the newly updated tuple and finds 0 matches.

### 3. Composite Foreign Keys & Ownership Verification
- `findByResourceIdAndTransactionId(resourceId, txUuid)` enforces that commit and release operations are strictly scoped to the transaction owning the reservation.

---

## 4. Test Evidence

Executed full clean test suite:
```powershell
.\gradlew.bat clean test
```

### Results Summary
- **taef-core**: 88 tests, 0 failures, 0 skipped
- **taef-server**: 58 tests, 0 failures, 0 skipped
- **taef-simulator**: 0 tests
- **Total Tests**: **146 tests**
- **Failures**: **0**
- **Skipped**: **0**
- **Build Outcome**: `BUILD SUCCESSFUL in 47s`

### Key Verified Tests
- `ResourceManagerImplIT > A. Two concurrent transactions attempting to reserve the same resource: exactly one succeeds`: **PASSED**
- `ResourceManagerImplIT > B. Same transaction calling reserve() twice behaves idempotently without duplicates`: **PASSED**
- `ResourceManagerImplIT > C. Pre-existing resource with AVAILABLE status is successfully reserved`: **PASSED**
- `ResourceManagerImplIT > D. Existing resource already RESERVED by another transaction fails deterministically`: **PASSED**
- `ResourceManagerImplIT > E. commit() and release() return resource to AVAILABLE and allow subsequent reservation`: **PASSED**
- `ResourceReconciliationEndpointIT > 9. Reconciliation retry after partial failure: only remaining RESERVED reservations are processed`: **PASSED**

---

## 5. Architectural & Guardrail Verification

- [x] **V1__init.sql is completely untouched**: Verified via `git diff` (zero changes).
- [x] **No core decision or fusion files modified**: `FusionEngine`, `FusionConfig`, `RecoveryDecisionEngine`, `RecoveryDecisionConfig`, `StandardRecoveryOrchestrator`, `RecoveryExecutionService`, `StateTransitionValidator` are all untouched.
- [x] **No external dependencies added**: All hardening relies on standard Spring Data JPA and native PostgreSQL 16 semantics.

---

## 6. Remaining Risks & Observations

1. **Reservation Expiration / Leases (Future Scope):**
   `resource_reservations` contains an `expires_at` column in `V1__init.sql`, but automatic background TTL expiration / lease reaping is not yet implemented (deferred to Phase 7 or later background reaper).
2. **PostgreSQL Specificity:**
   The `ON CONFLICT (resource_id) DO NOTHING` syntax is PostgreSQL-specific. TAEF uses PostgreSQL in production and Testcontainers in integration tests, so this is fully compatible.

---

## 7. Final Verdict

Phase 6 local resource reservation and reconciliation is **fully hardened and safe for concurrent use**. Race conditions (TOCTOU) and simultaneous multi-transaction reservations on identical resources have been eliminated with database-enforced row locks.
