# TAEF Phase 6.1 — Concurrency & Reservation Safety Hardening Guide

## 1. Why the Phase 6 Concurrency Bug Existed

During Phase 6, the resource reservation mechanism was initially introduced to manage local resources:
```java
// Phase 6 initial naive implementation in ResourceManagerImpl:
Optional<ResourceReservationEntity> existing = resourceReservationRepository
    .findByResourceIdAndTransactionId(resourceId, txUuid);
if (existing.isPresent()) return;

resourceRepository.findById(resourceId).orElseGet(() -> {
    return resourceRepository.save(new ResourceEntity(resourceId, "GENERIC", "AVAILABLE"));
});

ResourceReservationEntity reservation = new ResourceReservationEntity(
    resourceId, txUuid, ReservationStatus.RESERVED.name(), Instant.now(), null
);
resourceReservationRepository.save(reservation);
```

Two high-severity flaws existed:
1. **Time-Of-Check to Time-Of-Use (TOCTOU) Insertion Race (R1):**
   `findById(resourceId)` checked if the resource row existed in the `resources` table. If absent, both threads attempted to execute `save()`. The second thread threw a duplicate key constraint violation (`resources_pkey`). Under PostgreSQL transactional semantics, an unhandled unique violation inside an active transaction marks the transaction as permanently aborted (`25P02: current transaction is aborted, commands ignored until end of transaction block`), invalidating any subsequent statements in that transaction block.
2. **Absence of Resource Exclusivity Enforcement (R2):**
   `resources.status` was never transitioned from `AVAILABLE` to `RESERVED`, and `reserve()` never verified whether another transaction was currently holding the resource. Two distinct transactions could concurrently execute `reserve(R, txA)` and `reserve(R, txB)` for the same physical resource without error, breaking mutual exclusivity.

---

## 2. TOCTOU Explained Using our TAEF Example

Consider two concurrent distributed transactions, `tx1` and `tx2`, attempting to reserve the physical resource `PAYMENT` at the same instant:

```
Thread 1 (tx1)                                      Thread 2 (tx2)
------------------------------------                ------------------------------------
1. findById("PAYMENT") -> Empty                     1. findById("PAYMENT") -> Empty
2. inserts ResourceEntity("PAYMENT") [OK]
                                                    2. inserts ResourceEntity("PAYMENT") [Collision!]
                                                       -> throws PSQLException: duplicate key (resources_pkey)
                                                       -> PostgreSQL marks tx2 as ABORTED
3. inserts ResourceReservationEntity(PAYMENT, tx1)
4. tx1 commits successfully
                                                    3. tx2 tries further work -> ABORTED error
```

Even if `PAYMENT` already existed in the table:
```
Thread 1 (tx1)                                      Thread 2 (tx2)
------------------------------------                ------------------------------------
1. Reads resources.status -> 'AVAILABLE'            1. Reads resources.status -> 'AVAILABLE'
2. Creates reservation for tx1                      2. Creates reservation for tx2
Both transactions believe they own PAYMENT simultaneously!
```

---

## 3. Exact Database Operation Used to Prevent the Race

We solved this entirely at the database level using two atomic operations in `ResourceRepository`:

### 1. Atomic Upsert Without Aborting Transaction Block
```sql
INSERT INTO resources (resource_id, resource_type, status)
VALUES (:resourceId, 'GENERIC', 'AVAILABLE')
ON CONFLICT (resource_id) DO NOTHING
```
- Handled natively by PostgreSQL 16 engine.
- If the row exists, PostgreSQL takes no action.
- Critically, **no duplicate key exception is raised**, and the PostgreSQL transaction remains valid and active.

### 2. Atomic Conditional Update with Row-Level Lock
```sql
UPDATE resources
SET status = 'RESERVED'
WHERE resource_id = :resourceId AND status = 'AVAILABLE'
```
- Under PostgreSQL `READ_COMMITTED` isolation, executing `UPDATE` against a row takes an exclusive row-level write lock (`FOR UPDATE`).
- If Thread 1 acquires the lock, it verifies `status = 'AVAILABLE'`, transitions it to `'RESERVED'`, and updates 1 row (`updatedRows == 1`).
- Thread 2 waits on the row-level lock. As soon as Thread 1's statement finishes, Thread 2 re-evaluates the `WHERE` clause against the newly updated row version. Because `status` is now `'RESERVED'` (not `'AVAILABLE'`), the `WHERE` predicate evaluates to false, matching 0 rows (`updatedRows == 0`).
- Thread 2 immediately sees `updatedRows == 0` and throws `IllegalStateException("Resource " + resourceId + " is not available for reservation")`.

---

## 4. Why Java `synchronized` Locking is Insufficient

1. **Multi-Node Invalidation:** In a distributed architecture or clustered deployment (multiple pods/instances of `taef-server`), in-memory locks (`synchronized`, `ReentrantLock`, `ConcurrentHashMap`) only guard within a single JVM. Two different JVMs can concurrently interleave operations against the shared PostgreSQL database.
2. **Transaction Commit Window:** Even in a single JVM, `synchronized (this)` releases its lock before Spring's `@Transactional` commit completes. A second thread could acquire the Java monitor while the first thread's transaction is still flushing or committing, observing uncommitted or stale state.
3. **Database Authority:** The relational database is the single source of truth for transaction state and ACID invariants. Enforcing concurrency constraints at the database engine guarantees safety regardless of client clustering, JVM restarts, or connection pool topologies.

---

## 5. PostgreSQL Row-Level Locking & Atomic Update Behavior

In PostgreSQL `READ_COMMITTED`:
- When an `UPDATE` executes, it evaluates row visibility and locks candidate rows.
- If a target row is already being updated or locked by another concurrent transaction, the second transaction pauses and blocks until the first transaction finishes.
- Once the first transaction completes, the second transaction re-evaluates the `WHERE` clause using the latest committed tuple version (MVCC tuple chaining).
- If the condition (`status = 'AVAILABLE'`) is no longer satisfied, the row is skipped.
- Return value: JDBC executeUpdate returns the exact count of modified rows. In our repository:
  - Return `1`: Lock acquired and state transitioned.
  - Return `0`: Resource is unavailable or does not exist.

---

## 6. Resource Ownership Model

- **Resource Entity (`resources` table):**
  - Columns: `resource_id` (PK), `resource_type`, `status` (`AVAILABLE` or `RESERVED`).
  - Represents physical capability/token exclusivity.
- **Reservation Entity (`resource_reservations` table):**
  - Columns: `reservation_id` (PK), `resource_id` (FK), `transaction_id` (FK), `status` (`RESERVED`, `COMMITTED`, `RELEASED`), `reserved_at`, `expires_at`.
  - Links a specific transaction to a leased resource.
- **Strict Ownership Invariant:**
  - `commit(resourceId, transactionId)` and `release(resourceId, transactionId)` require looking up by composite `(resourceId, transactionId)`. A transaction cannot commit or release another transaction's reservation.

---

## 7. Reservation State Lifecycle

```
       createTransaction(orderId, [resId])
                       |
                       v
         [ resources.status = 'AVAILABLE' ]
                       |
                       | lockAndReserve(resId) == 1
                       v
         [ resources.status = 'RESERVED' ]
         [ resource_reservations.status = 'RESERVED' ]
                       |
       +---------------+---------------+
       |                               |
       | VERIFIED_SUCCESS              | VERIFIED_FAILURE
       v (commit)                      v (release)
 [ res_reservations = COMMITTED ]  [ res_reservations = RELEASED ]
 [ resources.status = AVAILABLE ]  [ resources.status = AVAILABLE ]
```

---

## 8. Retry Behavior After Partial Reconciliation

In Phase 6, if reconciliation partially failed (e.g., 1 resource committed, 1 resource failed), a subsequent retry would re-process already committed or released resources.

In Phase 6.1, `ResourceReconciliationService` queries only active reservations:
```java
List<ResourceReservationEntity> reservations =
        resourceReservationRepository.findByTransactionIdAndStatus(uuid, "RESERVED");
```
- Already `COMMITTED` resources are skipped.
- Already `RELEASED` resources are skipped.
- Only resources still in `RESERVED` status are passed to `resourceReconciler.reconcile(...)`.
- Idempotency guards in `ResourceManagerImpl.commit(...)` and `release(...)` provide a secondary layer of protection:
```java
if (ReservationStatus.COMMITTED.name().equals(reservation.getStatus())) {
    return;
}
```

---

## 9. Modified and Created Classes

| Class | Location | Status | Responsibility |
|---|---|---|---|
| `ResourceRepository` | `taef-server/persistence` | Modified | Added native `insertIfAbsent` (`ON CONFLICT DO NOTHING`), `lockAndReserve`, and `updateStatus`. |
| `ResourceReservationRepository` | `taef-server/persistence` | Modified | Added `findByTransactionIdAndStatus(UUID, String)` for targeted retry filtering. |
| `ResourceManagerImpl` | `taef-server/resource` | Hardened | Idempotency checks, atomic upsert, atomic conditional update, and ownership verification. |
| `ResourceReconciliationService` | `taef-server/engine` | Hardened | Filters retry reconciliation to only `RESERVED` records. |
| `ResourceManagerImplIT` | `taef-server/src/test` | Created | Multi-threaded concurrent integration tests verifying mutual exclusivity, idempotency, and lifecycle. |
| `ResourceReconciliationEndpointIT` | `taef-server/src/test` | Updated | Added retry integration test proving only remaining `RESERVED` reservations are re-processed. |
| `EvidenceFusionEndpointIT` | `taef-server/src/test` | Updated | Added `@BeforeEach` test isolation cleanup for reservation tables. |
| `RecoveryDecisionEndpointIT` | `taef-server/src/test` | Updated | Added `@BeforeEach` test isolation cleanup for reservation tables. |
| `RecoveryExecutionEndpointIT` | `taef-server/src/test` | Updated | Added `@BeforeEach` test isolation cleanup for reservation tables. |

---

## 10. Runtime Sequence for Two Concurrent Transactions

```
TxA (Thread 1)             Database (PostgreSQL)            TxB (Thread 2)
      |                              |                              |
      |-- insertIfAbsent(R) -------->|                              |
      |                              |<-- insertIfAbsent(R) --------|
      |                              |  (ON CONFLICT DO NOTHING)    |
      |                              |                              |
      |-- lockAndReserve(R) -------->|                              |
      |   (acquires row lock)        |                              |
      |   (status: AVAIL -> RES)     |-- lockAndReserve(R) -------->|
      |<-- returns 1 (SUCCESS)       |   (blocks waiting for lock)  |
      |                              |                              |
      |-- insert reservation(R,TxA)->|                              |
      |                              |   (TxA locks released)       |
      |                              |   (TxB rechecks WHERE cond)  |
      |                              |   (status != AVAIL)          |
      |                              |<-- returns 0 (FAILED)        |
      |                              |                              |
      |                              |   throws IllegalStateEx <----|
      v                              v                              v
```

---

## 11. Viva Questions and Answers

### Q1: Why did we use `ON CONFLICT DO NOTHING` instead of Java catch blocks for duplicate key exceptions?
**Answer:** In PostgreSQL, any SQL error that violates a table constraint automatically puts the entire active transaction into the aborted error state (`25P02: current transaction is aborted`). Even if the Java application catches the Spring `DataIntegrityViolationException`, no further SQL statements can execute within that same transaction without failing. `ON CONFLICT DO NOTHING` handles the conflict inside the PostgreSQL engine without raising an exception, keeping the transaction block healthy.

### Q2: How does `lockAndReserve` guarantee mutual exclusivity under PostgreSQL `READ_COMMITTED`?
**Answer:** `UPDATE resources SET status = 'RESERVED' WHERE resource_id = :id AND status = 'AVAILABLE'` acquires an exclusive row-level write lock. If two transactions execute this simultaneously, one acquires the lock first. When the second transaction gets its turn, PostgreSQL re-evaluates the `WHERE` clause against the latest committed row version. Since `status` was changed to `'RESERVED'`, the condition fails and 0 rows are updated, allowing the second transaction to fail deterministically.

### Q3: How is retry efficiency improved in Phase 6.1?
**Answer:** `ResourceReconciliationService` queries `findByTransactionIdAndStatus(uuid, "RESERVED")` rather than fetching all reservations for the transaction. If a previous reconciliation attempt succeeded on 3 out of 4 resources, retry only dispatches the 1 remaining `RESERVED` resource to the reconciler.

---

## 12. Verification Summary

```
BUILD SUCCESSFUL
146 tests completed, 0 failed, 0 skipped
- taef-core: 88 tests
- taef-server: 58 tests
- taef-simulator: 0 tests
Build Duration: 47s
```
