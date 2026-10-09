# TAEF Phase 6: Recovery Action & Resource Reconciliation — Learning & Architectural Reference

> **Project**: Trust-Adaptive Evidence Fusion Engine for Distributed Transaction Recovery (TAEF)  
> **Phase**: 6 &mdash; Recovery Action & Resource Reconciliation  
> **Status**: Implemented, Verified, Fully Tested (140/140 Tests Passing)  

---

## Table of Contents
1. [Executive Summary & Purpose](#1-executive-summary--purpose)
2. [The Core Conceptual Distinction: Phase 5 vs Phase 6](#2-the-core-conceptual-distinction-phase-5-vs-phase-6)
3. [Component Reference (Every File, Class, Interface, Enum)](#3-component-reference-every-file-class-interface-enum)
   - [taef-core Domain & SPI Layer](#taef-core-domain--spi-layer)
   - [taef-server Application & Persistence Layer](#taef-server-application--persistence-layer)
4. [Resource Lifecycle & Reservation Statuses](#4-resource-lifecycle--reservation-statuses)
5. [State Machine Integration & Terminal Transitions](#5-state-machine-integration--terminal-transitions)
6. [Idempotency & Re-Reconciliation Guarantees](#6-idempotency--re-reconciliation-guarantees)
7. [Fault Tolerance & Partial Failure Semantics](#7-fault-tolerance--partial-failure-semantics)
8. [Data Model & Schema Alignment](#8-data-model--schema-alignment)
9. [Complete End-to-End Architectural Flow](#9-complete-end-to-end-architectural-flow)
10. [Walkthrough of 4 Concrete Reconciliation Scenarios](#10-walkthrough-of-4-concrete-reconciliation-scenarios)
11. [Verification & Test Baseline](#11-verification--test-baseline)

---

## 1. Executive Summary & Purpose

Phase 6 ("Recovery Action & Resource Reconciliation") is the culmination of the TAEF transaction lifecycle. Until Phase 5, transactions reached intermediate verified states (`VERIFIED_SUCCESS`, `VERIFIED_FAILURE`) based on fused evidence and threshold decisions. However, distributed transactions lock or reserve physical and logical resources (such as payment authorizations, inventory locks, flight seats, hotel bookings).

Phase 6 implements the authoritative **Resource Reconciliation** layer:
- **When a transaction is `VERIFIED_SUCCESS`**: All reservations are committed (`COMMITTED`), and the transaction transitions to its terminal state **`COMPLETED`**.
- **When a transaction is `VERIFIED_FAILURE`**: All reservations are released/compensated (`RELEASED`), and the transaction transitions to its terminal state **`COMPENSATED`**.
- **Idempotency**: Once in `COMPLETED` or `COMPENSATED`, repeated reconciliation calls return `ALREADY_RECONCILED` with 0 mutations and zero duplicate audit events.
- **Fail-Safe**: If any reservation fails to commit or release, the transaction state is preserved for operator retry, and does not transition prematurely to a terminal state.

---

## 2. The Core Conceptual Distinction: Phase 5 vs Phase 6

| Concern | Phase 5: Recovery Execution | Phase 6: Resource Reconciliation |
| :--- | :--- | :--- |
| **Input State** | `IN_DOUBT` or `RECOVERY_REQUIRED` | `VERIFIED_SUCCESS` or `VERIFIED_FAILURE` |
| **Core Input** | `RecoveryDecision` (fused evidence & threshold) | Current Transaction State + Associated Reservations |
| **Output State** | `VERIFIED_SUCCESS`, `VERIFIED_FAILURE`, `MANUAL_ESCALATION` | `COMPLETED` or `COMPENSATED` (Terminal States) |
| **Side Effects** | Evaluates pipeline & updates transaction state | Commits or Releases local resource reservations in DB |
| **Trigger Endpoint** | `POST /transactions/{id}/recovery/execute` | `POST /transactions/{id}/reconcile` |
| **State Nature** | Non-terminal protocol determination | Terminal resource finalization |

---

## 3. Component Reference (Every File, Class, Interface, Enum)

### taef-core Domain & SPI Layer
Pure Java 21+, zero Spring or database dependencies.

1. **`com.taef.core.model.ReservationStatus`**
   - Enum: `RESERVED`, `COMMITTED`, `RELEASED`.
   - Represents the lifecycle state of an individual resource reservation.

2. **`com.taef.core.model.ReconciliationStatus`**
   - Enum: `RECONCILED`, `ALREADY_RECONCILED`, `FAILED`, `NOT_APPLICABLE`.
   - Represents the high-level outcome of a reconciliation attempt.

3. **`com.taef.core.model.ResourceReconciliationResult`**
   - Record: `(String transactionId, ReconciliationStatus status, int reservationsProcessed, String message)`.
   - Immutable transfer object returned by `ResourceReconciler`.

4. **`com.taef.core.engine.ResourceManager`**
   - Interface:
     ```java
     void reserve(String resourceId, String transactionId);
     void commit(String resourceId, String transactionId);
     void release(String resourceId, String transactionId);
     ```

5. **`com.taef.core.engine.ResourceReconciler`**
   - Interface:
     ```java
     ResourceReconciliationResult reconcile(String transactionId, TransactionState state, List<String> resourceIds);
     ```

6. **`com.taef.core.engine.StandardResourceReconciler`**
   - Authoritative implementation of `ResourceReconciler`.
   - Evaluates input state, iterates resources, commits or releases via `ResourceManager`, and catches failures.

7. **`com.taef.core.engine.StandardResourceReconcilerTest`**
   - 12 comprehensive unit tests validating:
     - Null parameter handling.
     - `VERIFIED_SUCCESS` committing all reservations.
     - `VERIFIED_FAILURE` releasing all reservations.
     - Partial failure semantics on exception.
     - Idempotent `COMPLETED` and `COMPENSATED` terminal checks.
     - Non-reconcilable states (`CREATED`, `RUNNING`, `IN_DOUBT`, etc.) returning `NOT_APPLICABLE`.

---

### taef-server Application & Persistence Layer

1. **`com.taef.server.persistence.ResourceEntity`**
   - JPA entity mapped to the existing `resources` table:
     - `resource_id` (PK, VARCHAR 100)
     - `resource_type` (VARCHAR 50)
     - `status` (VARCHAR 20, default 'AVAILABLE')

2. **`com.taef.server.persistence.ResourceReservationEntity`**
   - JPA entity mapped to the existing `resource_reservations` table:
     - `reservation_id` (BIGSERIAL PK)
     - `resource_id` (VARCHAR 100 FK to resources)
     - `transaction_id` (UUID FK to transactions)
     - `status` (VARCHAR 20)
     - `reserved_at` (TIMESTAMP)
     - `expires_at` (TIMESTAMP)

3. **`com.taef.server.persistence.ResourceRepository`**
   - Spring Data JPA repository for `ResourceEntity`.

4. **`com.taef.server.persistence.ResourceReservationRepository`**
   - Spring Data JPA repository for `ResourceReservationEntity`.
   - Provides `findByTransactionId(UUID)` and `findByResourceIdAndTransactionId(String, UUID)`.

5. **`com.taef.server.resource.ResourceManagerImpl`**
   - Implements `com.taef.core.engine.ResourceManager`.
   - Handles auto-upsert of `ResourceEntity` and creation/update of `ResourceReservationEntity` rows.
   - Manages resource statuses (`RESERVED` -> `COMMITTED` / `RELEASED`) and restores `resources.status` to `AVAILABLE`.

6. **`com.taef.server.engine.TransactionCoordinatorImpl`**
   - Injected with `ResourceManager`.
   - Updated `createTransaction(orderId, resourceIds)`: automatically calls `resourceManager.reserve(resId, txId)` for each supplied resource.

7. **`com.taef.server.config.ResourceReconciliationConfig`**
   - Exposes `@Bean public ResourceReconciler resourceReconciler(ResourceManager resourceManager)`.

8. **`com.taef.server.engine.ResourceReconciliationService`**
   - Orchestrates server-side transactional reconciliation.
   - Retrieves active reservations for the transaction, delegates to `ResourceReconciler`, and triggers `TransactionCoordinator.transitionTo` on success (`COMPLETED` or `COMPENSATED`).

9. **`com.taef.server.controller.TransactionController`**
   - Exposes `POST /transactions/{id}/reconcile`.
   - Returns 200 OK with `ReconciliationResponse` (or 404 if transaction does not exist).

10. **`com.taef.server.controller.ResourceReconciliationEndpointIT`**
    - 8 end-to-end Testcontainers integration tests validating all happy paths, terminal idempotency, non-reconcilable states, empty resource lists, and complete REST lifecycle.

---

## 4. Resource Lifecycle & Reservation Statuses

```
                   [Transaction Created]
                            │
                            ▼
                   ┌─────────────────┐
                   │    RESERVED     │
                   └─────────────────┘
                            │
           ┌────────────────┴────────────────┐
           │ (Reconcile)                     │ (Reconcile)
           ▼                                 ▼
   [VERIFIED_SUCCESS]                [VERIFIED_FAILURE]
           │                                 │
           ▼                                 ▼
┌─────────────────────┐           ┌─────────────────────┐
│      COMMITTED      │           │      RELEASED       │
└─────────────────────┘           └─────────────────────┘
```

---

## 5. State Machine Integration & Terminal Transitions

The Phase 0 `StateTransitionValidator` strictly defines:
```
VERIFIED_SUCCESS  ->  COMPLETED    (Legal)
VERIFIED_FAILURE  ->  COMPENSATED  (Legal)
COMPLETED         ->  *            (Illegal - Terminal State)
COMPENSATED       ->  *            (Illegal - Terminal State)
```

In Phase 6:
- `TransactionCoordinator.transitionTo(...)` is called **only after** all reservations have successfully been committed or released.
- The state transition generates an audit entry in `transaction_events` with the count of reconciled reservations in the `reason` field.

---

## 6. Idempotency & Re-Reconciliation Guarantees

If a client or automated retry mechanism calls `POST /transactions/{id}/reconcile` multiple times:
1. First call: transitions `VERIFIED_SUCCESS -> COMPLETED`, commits reservations, returns `RECONCILED`.
2. Second call: inspects state (`COMPLETED`), recognizes terminal state, returns `ALREADY_RECONCILED` with `reservationsProcessed = 0`.
3. Zero mutations are performed on the second call, and no spurious events are logged in `transaction_events`.

---

## 7. Fault Tolerance & Partial Failure Semantics

If an unexpected database error or constraint violation occurs during `commit` or `release`:
1. `StandardResourceReconciler` catches the exception.
2. It returns `ReconciliationStatus.FAILED` along with the number of reservations processed prior to the failure.
3. `ResourceReconciliationService` **aborts** the transaction transition.
4. The transaction remains in `VERIFIED_SUCCESS` or `VERIFIED_FAILURE`, allowing operators or retries to remediate without state corruption.

---

## 8. Data Model & Schema Alignment

Phase 6 operates **100% on the original `V1__init.sql` schema** without requiring new migrations:

```sql
CREATE TABLE resources (
  resource_id   VARCHAR(100) PRIMARY KEY,
  resource_type VARCHAR(50)  NOT NULL,
  status        VARCHAR(20)  NOT NULL DEFAULT 'AVAILABLE'
);

CREATE TABLE resource_reservations (
  reservation_id BIGSERIAL    PRIMARY KEY,
  resource_id    VARCHAR(100) NOT NULL REFERENCES resources(resource_id),
  transaction_id UUID         NOT NULL REFERENCES transactions(transaction_id),
  status         VARCHAR(20)  NOT NULL,
  reserved_at    TIMESTAMP    NOT NULL DEFAULT now(),
  expires_at     TIMESTAMP
);
```

---

## 9. Complete End-to-End Architectural Flow

```
+-----------------------------------------------------------------------------------+
|                                 TAEF ARCHITECTURE                                 |
+-----------------------------------------------------------------------------------+

   Client Request
        │
        ▼
   POST /transactions/{id}/reconcile
        │
        ▼
┌─────────────────────────────────────────────────────────────┐
│                TransactionController                        │
└──────────────────────────────┬──────────────────────────────┘
                               │
                               ▼
┌─────────────────────────────────────────────────────────────┐
│             ResourceReconciliationService                   │
│                                                             │
│   1. Fetch Transaction & Current State                      │
│   2. Fetch Reservations from ResourceReservationRepository  │
│   3. Delegate to ResourceReconciler                         │
└───────────────┬──────────────────────────────▲──────────────┘
                │                              │
                ▼                              │
┌───────────────────────────────┐              │
│   StandardResourceReconciler  │              │
│                               │              │
│   - If COMPLETED/COMPENSATED: │              │
│     return ALREADY_RECONCILED ├──────────────┘
│                               │
│   - If VERIFIED_SUCCESS:      │
│     loop resourceManager.commit
│                               │
│   - If VERIFIED_FAILURE:      │
│     loop resourceManager.release
└───────────────┬───────────────┘
                │
                ▼
┌─────────────────────────────────────────────────────────────┐
│                     ResourceManagerImpl                     │
│                                                             │
│   - Updates resource_reservations (COMMITTED / RELEASED)    │
│   - Restores resources.status (AVAILABLE)                   │
└─────────────────────────────────────────────────────────────┘
                               │ (All Succeeded)
                               ▼
┌─────────────────────────────────────────────────────────────┐
│                 TransactionCoordinator                      │
│                                                             │
│   - Transitions State (COMPLETED / COMPENSATED)             │
│   - Appends Audit Event to transaction_events               │
+-------------------------------------------------------------+
```

---

## 10. Walkthrough of 4 Concrete Reconciliation Scenarios

### Scenario 1: Successful Order & Payment Commit
1. **Creation**: Transaction `TX-100` created with `["RES-PAY-1", "RES-INV-1"]`. Both recorded as `RESERVED`.
2. **Lifecycle**: Advances to `RUNNING` &rarr; `IN_DOUBT` &rarr; Evidence collected &rarr; Recovery executed &rarr; `VERIFIED_SUCCESS`.
3. **Reconcile**: `POST /transactions/TX-100/reconcile` invoked.
4. **Action**: `RES-PAY-1` and `RES-INV-1` updated to `COMMITTED`. Resources marked `AVAILABLE`.
5. **State Transition**: `VERIFIED_SUCCESS` &rarr; `COMPLETED`. Event logged: `"Reconciliation committed 2 resource reservation(s)"`.
6. **HTTP Response**: `200 OK`, `status: "RECONCILED"`, `stateAfter: "COMPLETED"`, `reservationsProcessed: 2`.

### Scenario 2: Aborted Transaction & Resource Release
1. **Creation**: Transaction `TX-200` created with `["RES-PAY-2", "RES-INV-2"]`.
2. **Lifecycle**: Advances to `VERIFIED_FAILURE`.
3. **Reconcile**: `POST /transactions/TX-200/reconcile` invoked.
4. **Action**: Reservations updated to `RELEASED`. Resources marked `AVAILABLE`.
5. **State Transition**: `VERIFIED_FAILURE` &rarr; `COMPENSATED`. Event logged: `"Reconciliation released 2 resource reservation(s)"`.
6. **HTTP Response**: `200 OK`, `status: "RECONCILED"`, `stateAfter: "COMPENSATED"`, `reservationsProcessed: 2`.

### Scenario 3: Idempotent Retry on Completed Transaction
1. **Context**: Transaction `TX-100` is already in state `COMPLETED`.
2. **Reconcile**: `POST /transactions/TX-100/reconcile` invoked again.
3. **Action**: `StandardResourceReconciler` detects `COMPLETED`. No database updates attempted.
4. **State Transition**: None. Zero new events in `transaction_events`.
5. **HTTP Response**: `200 OK`, `status: "ALREADY_RECONCILED"`, `stateAfter: "COMPLETED"`, `reservationsProcessed: 0`.

### Scenario 4: Premature Reconciliation Attempt
1. **Context**: Transaction `TX-300` is in `CREATED` or `RUNNING`.
2. **Reconcile**: `POST /transactions/TX-300/reconcile` invoked.
3. **Action**: `StandardResourceReconciler` detects non-verified state.
4. **HTTP Response**: `200 OK`, `status: "NOT_APPLICABLE"`, `stateBefore: "CREATED"`, `stateAfter: "CREATED"`, `reservationsProcessed: 0`.

---

## 11. Verification & Test Baseline

The test suite was executed across all modules via Gradle 9.7.1:

```powershell
.\gradlew.bat clean test
```

### Results Summary
* **taef-core Tests**: **88 passing** (22 state machine, 14 collector, 14 fusion, 12 decision, 14 execution, 12 reconciliation)
* **taef-server Tests**: **52 passing** (10 transaction, 4 collector, 4 fusion, 8 decision, 18 execution, 8 reconciliation)
* **Total Passing Tests**: **140 / 140**
* **Failures**: **0**
* **Errors**: **0**
* **Skipped**: **0**
* **Execution Time**: ~43s with PostgreSQL Testcontainers
