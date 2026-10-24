# TAEF Phase 11 — E-Commerce Domain Foundation & Participant Operations Guide

## 1. Executive Overview & Problem Statement

### 1.1 Transitioning from Abstract Recovery to Realistic E-Commerce Recovery Middleware
Throughout Milestone v1.0 (Phases 1–10), the Trust-Adaptive Evidence Fusion Engine (TAEF) developed the mathematical foundation (Dempster-Shafer belief fusion), deterministic state engine, row-lock concurrency control, active lease management, autonomous recovery workers, and enterprise observability.

However, an enterprise middleware engine cannot demonstrate its commercial value in a vacuum. To prove that TAEF solves real-world distributed transaction recovery, Milestone v2.0 transitions TAEF into an active **transaction-recovery middleware for e-commerce checkout**.

Distributed e-commerce checkouts across independent participant microservices (Payment Gateway, Inventory Management, Order Management) suffer from classic distributed failure modes:
1. **The "Lost Acknowledgement" Problem (Timeout After Commit):** A payment gateway charges the customer's card and updates its ledger to `SUCCESS`, but an ephemeral network timeout prevents the client from receiving the HTTP 200 response. The client experiences an HTTP 504 Gateway Timeout, leaving the order in an ambiguous `IN_DOUBT` state.
2. **Double-Charge Hazards:** Retrying an unacknowledged charge without robust server-side idempotency causes the customer to be billed multiple times.
3. **Inventory Race Conditions & Partial Failures:** Under peak traffic, inventory reservations must be atomic and pessimistic to prevent stock overselling, and failed downstream payments must result in clean release/compensation of reserved inventory.
4. **Disjoint Recovery Observability:** External evidence sources used by recovery coordinators must reliably discover participant outcomes using consistent correlation identifiers (`transactionId`).

### 1.2 Phase 11 Solution: Foundational Domain & Resilient Simulators
Phase 11 implements the foundational domain layer and participant microservice simulators:
- **Relational E-Commerce Domain (`taef-server`):** Database schema via Flyway migration `V3__ecommerce_schema.sql`, JPA domain entities (`ProductEntity`, `OrderEntity`, `OrderItemEntity`, `OrderStatus`), Spring Data repositories, query services, and a public catalog REST endpoint (`GET /api/products`, `GET /api/products/{id}`).
- **Operational Participant Simulators (`taef-simulator`):** Extended simulated endpoints for `POST /payment/charge`, `POST /inventory/reserve`, `POST /inventory/release`, and `POST /order/create`.
- **First-Check Idempotency Protection:** `PaymentServiceSim` guards against duplicate submissions, caching `PaymentRecord(status, paymentId)` and replaying the identical outcome without duplicate charging.
- **Ordered Invariant for Timeout-After-Commit:** Under `TIMEOUT_AFTER_COMMIT`, `PaymentServiceSim` commits `SUCCESS` into its status store *before* issuing the simulated HTTP 504 response, enabling TAEF's `PaymentEvidenceSource` to discover the committed state during autonomous recovery.
- **Synchronized Inventory Concurrency & Independence:** Thread-safe stock tracking prevents negative inventory under high contention, while maintaining strict separation between display catalog stock, simulated participant stock, and TAEF recovery locks.
- **100% Backward Compatibility:** All existing `GET/PUT /{service}/{id}/status` endpoints remain completely functional.

---

## 2. Architecture & Component Responsibilities

```
+---------------------------------------------------------------------------------------------------+
|                                       COMMERCE CLIENT / FRONTEND                                  |
+---------------------------------------------------------------------------------------------------+
       |                                   |                              |
 GET /api/products               POST /order/create             POST /payment/charge
       |                                   |                              |
       v                                   v                              v
+-------------------------------+  +-------------------------------+  +-------------------------------+
|       ProductController       |  |        OrderServiceSim        |  |       PaymentServiceSim       |
| - GET /api/products           |  | - POST /order/create          |  | - POST /payment/charge        |
| - GET /api/products/{id}      |  | - statusStore (SUCCESS/FAILED)|  | - paymentStore                |
+-------------------------------+  +-------------------------------+  |   (status, paymentId)         |
       |                                                              | - Idempotency Guard           |
       v                                                              | - TIMEOUT_AFTER_COMMIT        |
+-------------------------------+                                     +-------------------------------+
|         ProductService        |                                                     ^
| - getAllProducts()            |                                                     | Evidence Query
| - getProductById()            |                                                     | (GET /status)
+-------------------------------+                                                     |
       |                                                              +-------------------------------+
       v                                                              |      PaymentEvidenceSource    |
+-------------------------------+                                     | - queries /payment/{txId}     |
|   ProductRepository (JPA)     |                                     | - maps SUCCESS / FAILED       |
+-------------------------------+                                     +-------------------------------+
       |
       v
+---------------------------------------------------------------------------------------------------+
|                                        POSTGRESQL DATABASE                                        |
|  - products: catalog display items & stock_quantity                                               |
|  - orders & order_items: customer orders & line items (cascade persist)                           |
|  - resources: TAEF recovery locks (PRODUCT_PROD-KEYBOARD, etc. with status AVAILABLE)             |
+---------------------------------------------------------------------------------------------------+
```

### 2.1 Component Overview

| Component | Module | Responsibility |
|---|---|---|
| `V3__ecommerce_schema.sql` | `taef-server` | Flyway DDL for `products`, `orders`, `order_items`, and initial seeds (`PROD-KEYBOARD`, `PROD-MOUSE`, `PROD-HEADPHONES`, `PROD-MONITOR`) and corresponding TAEF `resources` rows. |
| `ProductEntity` | `taef-server` | JPA Entity modeling catalog products with price, display stock, and timestamps. |
| `OrderEntity` | `taef-server` | JPA Entity modeling customer orders, referencing TAEF `transaction_id`, with `@OneToMany` cascade persist/orphanRemoval to `OrderItemEntity`. |
| `OrderItemEntity` | `taef-server` | JPA Entity modeling individual order line items with product ID, quantity, and price. |
| `OrderStatus` | `taef-server` | Domain enum: `PENDING`, `COMPLETED`, `CANCELLED`, `FAILED`. |
| `ProductRepository` | `taef-server` | Spring Data repository with `findAllByOrderByCreatedAtAsc()`. |
| `OrderRepository` | `taef-server` | Spring Data repository with `@EntityGraph(attributePaths = {"items"}) Optional<OrderEntity> findByTransactionId(UUID transactionId)`. |
| `ProductService` | `taef-server` | Read-only service transforming `ProductEntity` into immutable `ProductDto` records. |
| `ProductController` | `taef-server` | Exposes `GET /api/products` and `GET /api/products/{id}`. |
| `PaymentServiceSim` | `taef-simulator` | Simulates payment gateway with `POST /payment/charge`, `PaymentRecord` store, idempotency guard, and `TIMEOUT_AFTER_COMMIT`/`DECLINED` fault injection. |
| `InventoryServiceSim` | `taef-simulator` | Simulates inventory warehouse with `POST /inventory/reserve`, `POST /inventory/release`, `stockStore`, and atomic synchronized decrement. |
| `OrderServiceSim` | `taef-simulator` | Simulates downstream order capture with `POST /order/create` and `TIMEOUT`/`FAILED` fault injection. |

---

## 3. Inventory Invariants & The Three-System Architecture

A fundamental design tenet established in Phase 11 is the **independence of the three inventory systems**:

```
+----------------------------------------------------------------------------------------------------+
|                                    THREE INDEPENDENT SYSTEMS                                       |
+----------------------------------------------------------------------------------------------------+
| 1. CATALOG DISPLAY STOCK:                                                                          |
|    - Table: products.stock_quantity (PostgreSQL)                                                   |
|    - Purpose: Public browsing and UI stock indicator ("In Stock: 10 items")                        |
|    - Lifecycle: Updated by Checkout Coordinator (Phase 12) upon finalization                        |
|                                                                                                    |
| 2. SIMULATED PARTICIPANT STOCK:                                                                    |
|    - Memory: InventoryServiceSim.stockStore (AtomicInteger)                                         |
|    - Purpose: Participant warehouse tracking stock decrement upon reservation                      |
|    - Lifecycle: Decremented on /inventory/reserve, restored on /inventory/release                  |
|                                                                                                    |
| 3. TAEF RECOVERY LOCKS:                                                                            |
|    - Table: resources.status & resource_reservations (PostgreSQL)                                  |
|    - Purpose: Distributed concurrency control & compensation locks                                 |
|    - Lifecycle: AVAILABLE -> RESERVED (with lease TTL) -> COMMITTED or RELEASED                    |
+----------------------------------------------------------------------------------------------------+
```

### 3.1 Why Committing a TAEF Reservation Does NOT Decrement Catalog Stock
- **Separation of Concerns:** TAEF is a **transaction recovery middleware**, not an ERP or warehouse database. TAEF's `resources` table tracks whether a resource is *locked for recovery* (`AVAILABLE`, `RESERVED`, `COMMITTED`).
- **Idempotency & Re-execution:** If committing a TAEF reservation decremented catalog stock, every autonomous retry by the `RecoveryWorker` would risk double-decrementing product stock.
- **Bridge in Phase 12:** The Phase 12 `CheckoutService` orchestrates all three systems:
  1. Claims a TAEF recovery lock (`reserve(txId, "PRODUCT_PROD-KEYBOARD")`).
  2. Dispatches `POST /inventory/reserve` to the inventory participant microservice.
  3. When the order transitions to terminal `COMPLETED`, decrements `products.stock_quantity`.

---

## 4. Runtime Flow Diagrams

### 4.1 Normal Payment Charge & Autonomous Recovery Evidence Capture

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant PaymentSim as PaymentServiceSim (Port 8081)
    participant Store as paymentStore (In-Memory)
    participant TAEF as TAEF Recovery Engine
    participant EvidenceSrc as PaymentEvidenceSource

    Client->>PaymentSim: POST /payment/charge (txId: "TX-1", amount: $89.99)
    PaymentSim->>Store: get("TX-1") -> null (idempotency check)
    PaymentSim->>Store: put("TX-1", PaymentRecord("SUCCESS", "PAY-987"))
    PaymentSim-->>Client: HTTP 200 OK (paymentId: "PAY-987", status: "SUCCESS")
    
    Note over TAEF,PaymentSim: In the event of downstream failure or recovery sweep:
    TAEF->>EvidenceSrc: query("TX-1")
    EvidenceSrc->>PaymentSim: GET /payment/TX-1/status
    PaymentSim->>Store: get("TX-1")
    PaymentSim-->>EvidenceSrc: HTTP 200 OK {"status": "SUCCESS"}
    EvidenceSrc-->>TAEF: Evidence("PAYMENT", "TX-1", ReportedState.SUCCESS, reliability: 0.95)
```

### 4.2 The "Lost Acknowledgement" Problem (TIMEOUT_AFTER_COMMIT)

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant PaymentSim as PaymentServiceSim (Port 8081)
    participant Store as paymentStore (In-Memory)
    participant TAEF as RecoveryWorker / TAEF Pipeline
    participant EvidenceSrc as PaymentEvidenceSource

    Client->>PaymentSim: POST /payment/charge (faultMode: "TIMEOUT_AFTER_COMMIT")
    PaymentSim->>Store: get(txId) -> null
    Note over PaymentSim,Store: ORDERING INVARIANT:<br/>1. Record SUCCESS in paymentStore FIRST
    PaymentSim->>Store: put(txId, PaymentRecord("SUCCESS", "PAY-456"))
    Note over PaymentSim,Client: 2. THEN issue simulated gateway timeout
    PaymentSim-->>Client: HTTP 504 Gateway Timeout (Simulated Lost ACK)
    
    Note over Client: Client transaction marks status IN_DOUBT
    
    Note over TAEF,PaymentSim: Autonomous Recovery Sweep Initiated
    TAEF->>EvidenceSrc: query(txId)
    EvidenceSrc->>PaymentSim: GET /payment/{txId}/status
    PaymentSim->>Store: get(txId)
    PaymentSim-->>EvidenceSrc: HTTP 200 OK {"status": "SUCCESS"}
    EvidenceSrc-->>TAEF: Evidence("PAYMENT", txId, ReportedState.SUCCESS)
    Note over TAEF: Dempster-Shafer fusion confirms commit.<br/>Transaction recovered to COMPLETED!
```

---

## 5. Failure Scenarios & Distributed Recovery Implications

### 5.1 Scenario A: Payment Declined (`faultMode = "DECLINED"`)
- **Behavior:** `PaymentServiceSim` stores `PaymentRecord("FAILED", null)` and returns HTTP 400 Bad Request.
- **Idempotent Replay:** If the checkout client retries the same `transactionId`, `PaymentServiceSim` immediately detects the previous failed record and replays HTTP 400 Bad Request with `"DECLINED"` without charging the card.
- **Evidence Implication:** `PaymentEvidenceSource.query(txId)` queries `GET /payment/{txId}/status`, receiving `{"status": "FAILED"}` which maps to `ReportedState.FAILED`. TAEF's Decision Engine determines `VERIFIED_FAILURE` and issues compensation to release any held inventory locks.

### 5.2 Scenario B: Timeout After Commit (`faultMode = "TIMEOUT_AFTER_COMMIT"`)
- **Behavior:** The payment processor succeeds internally, but network dropped the ACK.
- **Critical Invariant:** `paymentStore.put(txId, new PaymentRecord("SUCCESS", paymentId))` executes *before* `return ResponseEntity.status(504)`.
- **Evidence Implication:** When TAEF's `RecoveryWorker` claims the stuck `IN_DOUBT` transaction, `PaymentEvidenceSource` queries the endpoint and receives `SUCCESS`. Dempster-Shafer fusion combines this with other sources, transitioning the transaction to `COMPLETED` and committing reserved resources.

### 5.3 Scenario C: Insufficient Inventory & Out-of-Stock Fault
- **Behavior:** In `POST /inventory/reserve`, a synchronized lock checks all requested item quantities against `stockStore`. If requested quantity exceeds available stock (or `faultMode = "OUT_OF_STOCK"` is passed), no items are deducted, `statusStore.put(txId, "FAILED")` is recorded, and HTTP 409 Conflict is returned.
- **Evidence Implication:** `InventoryEvidenceSource.query(txId)` maps `FAILED` to `ReportedState.FAILED`, enabling TAEF to abort the distributed transaction safely.

### 5.4 Scenario D: Concurrent Reservation Contention
- **Problem:** Two concurrent checkouts attempt to reserve the final remaining unit of a product (`stock = 1`).
- **Solution:** A synchronized monitor lock (`synchronized(stockLock)`) encapsulates the check-and-decrement loop. Exactly one thread succeeds (returning HTTP 200 and setting stock to 0); the second thread detects insufficient stock and receives HTTP 409 Conflict. Stock never drops below zero.

### 5.5 Scenario E: Inventory Release & Evidence Mapping
- **Behavior:** When a transaction aborts or compensates, TAEF issues `POST /inventory/release`.
- **Restoration:** Quantities are refunded into `stockStore`, and `statusStore.put(txId, "RELEASED")` is set.
- **Evidence Mapping Contract:** When `InventoryEvidenceSource` queries `GET /inventory/{txId}/status`, it receives `{"status": "RELEASED"}`. `AbstractHttpEvidenceSource.mapStatusToReportedState()` maps any unrecognized status (not equal to `SUCCESS` or `FAILED`) to `ReportedState.UNKNOWN`.
- **Rationale:** Once released/compensated, the item is no longer "committed" or "failed"—it is released. Marking it `UNKNOWN` prevents stale confirmation from corrupting future fusion passes.

---

## 6. Evidence Correlation Contract

The following table summarizes how identifiers and statuses correlate across participant operations, status stores, HTTP endpoints, and TAEF evidence models:

| Participant Action | Identifier Key | statusStore Entry | GET /status Response | EvidenceSource Query | TAEF ReportedState |
|---|---|---|---|---|---|
| `POST /payment/charge` (Normal) | `request.transactionId()` | `PaymentRecord("SUCCESS", paymentId)` | `{"status": "SUCCESS"}` | `GET /payment/{txId}/status` | `ReportedState.SUCCESS` |
| `POST /payment/charge` (Declined) | `request.transactionId()` | `PaymentRecord("FAILED", null)` | `{"status": "FAILED"}` | `GET /payment/{txId}/status` | `ReportedState.FAILED` |
| `POST /payment/charge` (TimeoutAfterCommit)| `request.transactionId()` | `PaymentRecord("SUCCESS", paymentId)` | `{"status": "SUCCESS"}` | `GET /payment/{txId}/status` | `ReportedState.SUCCESS` |
| `POST /inventory/reserve` (Success) | `request.transactionId()` | `"SUCCESS"` | `{"status": "SUCCESS"}` | `GET /inventory/{txId}/status` | `ReportedState.SUCCESS` |
| `POST /inventory/reserve` (Out of Stock) | `request.transactionId()` | `"FAILED"` | `{"status": "FAILED"}` | `GET /inventory/{txId}/status` | `ReportedState.FAILED` |
| `POST /inventory/release` | `request.transactionId()` | `"RELEASED"` | `{"status": "RELEASED"}` | `GET /inventory/{txId}/status` | `ReportedState.UNKNOWN` |
| `POST /order/create` (Normal) | `request.transactionId()` | `"SUCCESS"` | `{"status": "SUCCESS"}` | `GET /order/{txId}/status` | `ReportedState.SUCCESS` |
| Unqueried / Default | Any ID | *(absent)* | `{"status": "UNKNOWN"}` | `GET /{svc}/{id}/status` | `ReportedState.UNKNOWN` |

---

## 7. Test Instructions & Verification Suite

### 7.1 Running Unit Tests in `taef-simulator`
Verifies all 25 participant operational and fault-injection unit tests:
```powershell
.\gradlew.bat :taef-simulator:test
```
What it verifies:
- `PaymentServiceSimTest`: Normal charge, DECLINED fault, TIMEOUT_AFTER_COMMIT persistence invariant, duplicate charge idempotency (success and declined), legacy GET/PUT status, invalid value rejection, and independence between legacy and POST operations.
- `InventoryServiceSimTest`: Normal reserve, natural out-of-stock, forced OUT_OF_STOCK fault, TIMEOUT fault, release stock restoration, concurrent reservation contention (1-unit race), reset endpoint, legacy status round-trip.
- `OrderServiceSimTest`: Normal create, TIMEOUT fault, FAILED fault, legacy round-trip.

### 7.2 Running E-Commerce Domain Integration Tests in `taef-server`
Verifies Flyway V3 migration, JPA entity lifecycle, resource correlation seeds, and REST endpoints against real PostgreSQL 16 Testcontainers:
```powershell
.\gradlew.bat :taef-server:test --tests "com.taef.server.ecommerce.EcommerceDomainIT"
```

### 7.3 Running Evidence Source Correlation Tests
Verifies HTTP evidence sources mapping participant status responses:
```powershell
.\gradlew.bat :taef-server:test --tests "com.taef.server.ecommerce.EvidenceSourceCorrelationIT"
```

### 7.4 Running the Full Multi-Module Test Suite
Runs all 240 automated tests across `taef-core`, `taef-server`, and `taef-simulator`:
```powershell
.\gradlew.bat test
```

---

## 8. Technical Viva Questions & Answers

### Q1: What happens if `POST /payment/charge` is called twice with the exact same `transactionId`?
**Answer:** The request hits the idempotency guard at the very start of `PaymentServiceSim.charge()`. The simulator checks `paymentStore.get(request.transactionId())`. If found, it returns the previously recorded outcome (e.g. HTTP 200 with the original `paymentId` and status, or HTTP 400 if it was declined) with message `(idempotent replay)` without re-processing, generating a new ID, or contacting an issuing bank.

### Q2: In `TIMEOUT_AFTER_COMMIT`, how does TAEF discover that the payment actually succeeded?
**Answer:** Under `TIMEOUT_AFTER_COMMIT`, `PaymentServiceSim` adheres to a strict ordering invariant: it writes `PaymentRecord("SUCCESS", paymentId)` into `paymentStore` *before* returning the simulated HTTP 504 Gateway Timeout. When the client's transaction enters `IN_DOUBT`, TAEF's `PaymentEvidenceSource` queries `GET /payment/{txId}/status`. The simulator reads the store and returns `{"status": "SUCCESS"}`, which maps to `ReportedState.SUCCESS`.

### Q3: Does committing a TAEF resource reservation decrement `products.stock_quantity` in the database?
**Answer:** No. TAEF's `resources` and `resource_reservations` tables manage *recovery locks* (`AVAILABLE`, `RESERVED`, `COMMITTED`), whereas `products.stock_quantity` represents the *catalog display stock*. Committing a TAEF reservation simply confirms that the recovery lock is permanent and cannot be hijacked. Catalog stock decrement is handled by the application's Checkout Coordinator in Phase 12 when an order completes.

### Q4: Why is the inventory simulator's stock tracking independent of the PostgreSQL database?
**Answer:** The simulator represents an external third-party participant microservice (such as an external warehouse management system). In a distributed architecture, external participants maintain their own state and do not share a database with the checkout coordinator or TAEF middleware.

### Q5: What `ReportedState` does an evidence source return after an inventory release?
**Answer:** It returns `ReportedState.UNKNOWN`. After `POST /inventory/release`, `InventoryServiceSim` sets the status to `"RELEASED"`. In `AbstractHttpEvidenceSource.mapStatusToReportedState()`, any status other than `"SUCCESS"` or `"FAILED"` defaults to `ReportedState.UNKNOWN`. This is deliberate: a released reservation is neutral and should not skew Dempster-Shafer belief towards commit or failure.

### Q6: How does the resource naming convention `PRODUCT_<productId>` enable Phase 12 checkout coordination?
**Answer:** Flyway migration `V3__ecommerce_schema.sql` seeds `resources` rows with `resource_id = 'PRODUCT_' || product_id` (e.g., `PRODUCT_PROD-KEYBOARD`). This enables the Phase 12 `CheckoutService` to deterministically derive the TAEF resource lock identifier directly from any order item's `productId` without requiring a secondary mapping table.

### Q7: What happens under concurrent inventory reservations when only one unit remains?
**Answer:** `InventoryServiceSim` protects its stock store with a monitor lock (`synchronized(stockLock)`). Both requests evaluate stock sequentially: the first acquires the lock, observes `stock == 1`, decrements it to 0, and returns HTTP 200. The second acquires the lock, observes `stock == 0`, leaves stock untouched, and returns HTTP 409 Conflict with `"FAILED"` status. Stock never becomes negative.

### Q8: Why are simulator unit tests placed in `taef-simulator` rather than `taef-server`?
**Answer:** Architectural isolation. `taef-simulator` is a standalone Spring Boot application modeling external participants. Placing its tests in `taef-simulator` ensures clean separation of concerns and prevents test classpath pollution. `taef-server` only tests its own evidence sources (`EvidenceSourceCorrelationIT`) against HTTP contracts.

### Q9: If a participant service returns HTTP 504, does that mean the operation failed?
**Answer:** No. An HTTP 504 indicates a communication or gateway timeout. The downstream participant may have aborted before execution, hung during processing, or committed successfully before the network connection dropped. In distributed transaction processing, a timeout produces an `IN_DOUBT` state, necessitating an evidence fusion engine like TAEF to independently verify the true state.

### Q10: How do V1, V2, and V3 Flyway migrations compose? Can V3 run without V1 and V2?
**Answer:** They compose sequentially. V1 creates core transaction, event, evidence, and resource tables. V2 alters `transactions` to add retry metadata and indices. V3 creates `products`, `orders`, and `order_items`, with `orders.transaction_id` having an explicit foreign key referencing `transactions(transaction_id)`. V3 cannot run without V1 because of this foreign key constraint.

### Q11: Why does `PaymentServiceSim` store a `PaymentRecord` instead of a plain String status?
**Answer:** For idempotent replays. When a client re-submits a previously charged transaction, returning HTTP 200 with status `"SUCCESS"` is insufficient—the client also requires the identical `paymentId` that was generated during the original charge. Storing `PaymentRecord(status, paymentId)` allows the simulator to faithfully reproduce the full response body.

### Q12: How does `OrderRepository.findByTransactionId` avoid `LazyInitializationException` when accessing order items?
**Answer:** It uses Spring Data JPA's `@EntityGraph(attributePaths = {"items"})` annotation. This instructs Hibernate to perform a SQL `LEFT OUTER JOIN` between `orders` and `order_items` during the initial query, eagerly populating the `items` collection in a single query while keeping the default entity mapping lazy for other contexts.
