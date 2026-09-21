# Phase 2 Learning Guide: Evidence Collector + Simulator Evidence Sources

---

## 1. What Phase 2 Does and Why TAEF Needs an Evidence Collector

In distributed transactional systems (such as an e-commerce platform orchestrating Payment, Order, and Inventory services), network partitions, service timeouts, and crashes often leave transactions in an **ambiguous state** (e.g., `IN_DOUBT`). 

Traditional systems either blindly retry (risking double charges) or trigger compensations (risking inventory inconsistency). The **TAEF (Transaction Ambiguity Elimination Framework)** takes a different approach: **it observes empirical evidence from independent, heterogeneous sources before taking any recovery action.**

**Phase 2 builds the sensory layer of TAEF:**
- It discovers and registers available evidence providers (`EvidenceSource`).
- When requested for a transaction, it queries each source across the network.
- It translates heterogeneous remote responses into standard TAEF `Evidence` models.
- It guarantees fault tolerance: if one source crashes or times out, the collector does not abort the collection or fail the transaction.
- It persists the empirical evidence and source reliability metadata into PostgreSQL (`evidence` and `evidence_sources` tables) according to the Phase 0 schema.
- It provides a manual REST trigger endpoint: `POST /transactions/{id}/evidence/collect`.

---

## 2. Architecture & System Overview

Below is the ASCII architecture of Phase 2 in the TAEF system:

```
+-----------------------------------------------------------------------------------------+
|                                    TAEF SERVER (:8080)                                  |
|                                                                                         |
|   HTTP Client / REST Trigger                                                            |
|        |                                                                                |
|        v                                                                                |
|   +---------------------------------------------------------------------------------+   |
|   | TransactionController                                                           |   |
|   |  - POST /transactions/{id}/evidence/collect                                     |   |
|   +---------------------------------------------------------------------------------+   |
|        |                                                                                |
|        v (delegates collection)                                                         |
|   +---------------------------------------------------------------------------------+   |
|   | EvidenceCollectorImpl (Spring @Service)                                         |   |
|   +---------------------------------------------------------------------------------+   |
|        |                               |                                                |
|        | 1. Discovers sources          | 3. Persists results                            |
|        v                               v                                                |
|   +--------------------------+    +-------------------------------------------------+   |
|   | EvidenceSourceRegistry   |    | Spring Data JPA Repositories                    |   |
|   | (Spring @Component)      |    |  - EvidenceRepository                           |   |
|   |                          |    |  - EvidenceSourceRepository                     |   |
|   +--------------------------+    +-------------------------------------------------+   |
|        |                                    |                        |                  |
|        | 2. Queries each source             v                        v                  |
|        |                              +---------------+       +------------------+      |
|        |                              | evidence      |       | evidence_sources |      |
|        |                              +---------------+       +------------------+      |
|        |                                        (PostgreSQL 16 Database)                |
|        +-----------------------------------+                                            |
|                  |                         |                                            |
|                  v                         v                                            |
|        +--------------------+    +--------------------+    +--------------------+       |
|        |PaymentEvidenceSrc  |    | OrderEvidenceSrc   |    |InventoryEvidenceSrc|       |
|        +--------------------+    +--------------------+    +--------------------+       |
+------------------|-------------------------|-------------------------|------------------+
                   | HTTP                    | HTTP                    | HTTP
                   v :8081                   v :8082                   v :8083
+-----------------------------------------------------------------------------------------+
|                                    TAEF SIMULATOR                                       |
|                                                                                         |
|   +----------------------+      +----------------------+      +---------------------+   |
|   | PaymentServiceSim    |      | OrderServiceSim      |      | InventoryServiceSim |   |
|   | GET /payment/{id}    |      | GET /order/{id}      |      | GET /inventory/{id} |   |
|   +----------------------+      +----------------------+      +---------------------+   |
+-----------------------------------------------------------------------------------------+
```

---

## 3. Sequence Diagram: Evidence Collection Flow

```
User/Client           TransactionController    EvidenceCollectorImpl   EvidenceSourceRegistry   EvidenceSources       Simulator (:8081-8083)  PostgreSQL
    |                           |                        |                       |                     |                        |                 |
    |-- POST /.../collect ----->|                        |                       |                     |                        |                 |
    |                           |-- collect(txId) ------>|                       |                     |                        |                 |
    |                           |                        |-- getAllSources() --->|                     |                        |                 |
    |                           |                        |<- [Payment,Order,Inv]-|                     |                        |                 |
    |                           |                        |                                             |                        |                 |
    |                           |                        |-- query(txId) ----------------------------->|                        |                 |
    |                           |                        |                                             |-- GET /payment/status >|                 |
    |                           |                        |                                             |<- {"status":"SUCCESS"}-|                 |
    |                           |                        |<- Evidence(PAYMENT, SUCCESS) ---------------|                        |                 |
    |                           |                        |                                             |                        |                 |
    |                           |                        |-- query(txId) [Order down] ---------------->|                        |                 |
    |                           |                        |                                             |-- GET /order/status -->X (timeout)       |
    |                           |                        |<- throws EvidenceSourceException -----------|                        |                 |
    |                           |                        |   [LOGS ERROR, DOES NOT ABORT]              |                        |                 |
    |                           |                        |                                             |                        |                 |
    |                           |                        |-- query(txId) ----------------------------->|                        |                 |
    |                           |                        |                                             |-- GET /inventory/status|                 |
    |                           |                        |                                             |<- {"status":"FAILED"}--|                 |
    |                           |                        |<- Evidence(INVENTORY, FAILED) --------------|                        |                 |
    |                           |                        |                                                                                        |
    |                           |                        |-- ensureSourcePersisted() ------------------------------------------------------------>|
    |                           |                        |-- save(EvidenceEntity) ---------------------------------------------------------------->|
    |                           |                        |                                                                                        |
    |                           |<- List<Evidence> ------|                                                                                        |
    |<- 200 OK (DTO Response) --|                        |                                                                                        |
```

---

## 4. Every New Class and Its Responsibility

| Class / Interface | Package | Responsibility |
|---|---|---|
| `EvidenceSourceEntity` | `com.taef.server.persistence` | JPA entity mapping the `evidence_sources` table. Records source ID, reliability score, and last update timestamp. |
| `EvidenceEntity` | `com.taef.server.persistence` | JPA entity mapping the `evidence` table. Stores `transaction_id`, `source_id`, `reported_state`, `reliability_at_capture`, and `captured_at`. |
| `EvidenceSourceRepository` | `com.taef.server.persistence` | Spring Data `CrudRepository<EvidenceSourceEntity, String>` for source metadata queries and upserts. |
| `EvidenceRepository` | `com.taef.server.persistence` | Spring Data `CrudRepository<EvidenceEntity, Long>` for persisting collected evidence rows. |
| `EvidenceSourceRegistry` | `com.taef.server.evidence` | In-memory thread-safe registry of `EvidenceSource` instances. Auto-wired with all Spring-managed `EvidenceSource` beans, rejects duplicate IDs, and provides read-only views. |
| `EvidenceSourceException` | `com.taef.server.evidence` | Unchecked exception thrown specifically when remote communication with an evidence source fails or times out. |
| `EvidenceCollectorImpl` | `com.taef.server.evidence` | Implements `com.taef.core.engine.EvidenceCollector`. Coordinates multi-source querying, handles source failures gracefully, persists evidence in PostgreSQL, and returns collected evidence. |
| `AbstractHttpEvidenceSource` | `com.taef.server.evidence.source` | Reusable base class for HTTP-based evidence sources. Handles `RestClient` setup, timeouts, JSON parsing, status-to-`ReportedState` conversion, and reliability updates. |
| `PaymentEvidenceSource` | `com.taef.server.evidence.source` | Concrete Spring `@Component` querying the Payment simulator on port 8081 (`sourceId = "PAYMENT"`, initial reliability = 0.95). |
| `OrderEvidenceSource` | `com.taef.server.evidence.source` | Concrete Spring `@Component` querying the Order simulator on port 8082 (`sourceId = "ORDER"`, initial reliability = 0.90). |
| `InventoryEvidenceSource` | `com.taef.server.evidence.source` | Concrete Spring `@Component` querying the Inventory simulator on port 8083 (`sourceId = "INVENTORY"`, initial reliability = 0.85). |
| `TransactionController` (updates) | `com.taef.server.controller` | Exposes `POST /transactions/{id}/evidence/collect` endpoint, checks transaction existence, triggers collector, and returns DTO response. |

---

## 5. Explaining the Core Contracts: EvidenceSource & EvidenceCollector

`taef-core` defines the framework-agnostic interfaces that the server layer implements:

### `EvidenceSource` (SPI)
```java
public interface EvidenceSource {
    String getSourceId();
    double getReliabilityScore();
    void updateReliability(boolean wasCorrect);
    Evidence query(String transactionId);
}
```
- **`getSourceId()`**: Unique identifier (e.g., `"PAYMENT"`, `"ORDER"`, `"INVENTORY"`).
- **`getReliabilityScore()`**: A floating-point score (0.0 to 1.0) representing historical reliability.
- **`updateReliability(boolean wasCorrect)`**: Adaptive feedback mechanism called when ground truth is later discovered.
- **`query(String transactionId)`**: Performs the inquiry against the source and returns an immutable `Evidence` object.

### `EvidenceCollector` (Engine)
```java
public interface EvidenceCollector {
    void registerSource(EvidenceSource source);
    List<Evidence> collect(String transactionId);
}
```
- **`registerSource(...)`**: Allows dynamic or programmatic registration of sources.
- **`collect(transactionId)`**: Coordinates gathering evidence from all registered sources for a given transaction.

---

## 6. How the Simulator Evidence Sources Work & Differ

All three simulator evidence sources extend `AbstractHttpEvidenceSource`:

| Source | Target Port | Path | Initial Reliability | Default Target |
|---|---|---|---|---|
| **PaymentEvidenceSource** | `8081` | `/payment/{id}/status` | `0.95` | Bank / Payment gateway log |
| **OrderEvidenceSource** | `8082` | `/order/{id}/status` | `0.90` | Order management database |
| **InventoryEvidenceSource** | `8083` | `/inventory/{id}/status` | `0.85` | Warehouse reservation system |

### How Remote HTTP Responses Become Core Evidence
1. The source uses Spring 6's modern `RestClient` with a strict **2-second connect/read timeout**.
2. It sends `GET {baseUrl}/{path}/{transactionId}/status`.
3. The simulator replies with JSON: `{"id": "...", "status": "SUCCESS"}`.
4. `AbstractHttpEvidenceSource` parses the status string:
   - `"SUCCESS"` -> `ReportedState.SUCCESS`
   - `"FAILED"` -> `ReportedState.FAILED`
   - `"TIMEOUT"` or `"UNKNOWN"` -> `ReportedState.UNKNOWN`
5. The source constructs the core `Evidence` object:
   ```java
   new Evidence(sourceId, transactionId, reportedState, Instant.now(), reliabilityScore);
   ```

---

## 7. How Evidence is Persisted in PostgreSQL

The database schema in `V1__init.sql` defines two tables for evidence:

### `evidence_sources`
Tracks metadata for known sources:
- `source_id`: Primary key (`VARCHAR(100)`).
- `reliability_score`: Float/double (`DOUBLE PRECISION`).
- `last_updated`: Timestamp (`TIMESTAMP`).

### `evidence`
Stores each empirical observation:
- `evidence_id`: Primary key (`BIGSERIAL`).
- `transaction_id`: Foreign key to `transactions.transaction_id`.
- `source_id`: Foreign key to `evidence_sources.source_id`.
- `reported_state`: String (`SUCCESS`, `FAILED`, `UNKNOWN`).
- `reliability_at_capture`: Snapshot of source reliability at the moment of inquiry.
- `captured_at`: Timestamp when evidence was gathered.

### The FK Dependency Rule
Before writing an `evidence` record, the collector checks `evidenceSourceRepository.findById(sourceId)`:
- If the source is not yet in `evidence_sources`, it inserts it.
- If it exists, it updates `reliability_score` and `last_updated`.
This guarantees that foreign key constraints (`REFERENCES evidence_sources(source_id)`) are never violated.

---

## 8. Critical Distinction: Source Failure vs. Reported Business Failure

One of the most important concepts in TAEF is the distinction between **source availability** and **business outcome**:

| Scenario | What Happened | How TAEF Handles It |
|---|---|---|
| **A. Reported SUCCESS** | Payment service responded 200 OK: `{"status": "SUCCESS"}` | Stored as `Evidence(ReportedState.SUCCESS)`. |
| **B. Reported FAILED** | Payment service responded 200 OK: `{"status": "FAILED"}` | Stored as `Evidence(ReportedState.FAILED)`. |
| **C. Reported UNKNOWN** | Simulator status is `"TIMEOUT"` or unknown | Stored as `Evidence(ReportedState.UNKNOWN)`. |
| **D. Source Communication Failure** | Payment service is down / unreachable / TCP reset / 500 error | **No Evidence record is created.** `EvidenceCollectorImpl` catches `Exception`, logs the error, and proceeds to query Order and Inventory. |

> [!CAUTION]
> **Why an unreachable source must NOT be marked as FAILED:**
> If a payment service times out or cannot be contacted, the payment might have actually succeeded on the bank side! Converting a network timeout into a `ReportedState.FAILED` would cause false compensations and financial loss. TAEF treats source failure as an observation absence, not as negative evidence.

---

## 9. Concrete Example: An Ambiguous E-Commerce Transaction

Imagine Transaction `TX-90210`:
1. The user placed an order. The network dropped before confirmation.
2. The transaction is in state `IN_DOUBT`.
3. `POST /transactions/TX-90210/evidence/collect` is called.
4. Evidence Collection results:
   - **Payment source (:8081)**: Responds 200 OK with `SUCCESS` (payment went through).
   - **Order source (:8082)**: Connection Refused (Order service crashed before recording).
   - **Inventory source (:8083)**: Responds 200 OK with `SUCCESS` (items reserved).
5. **Database state after collection:**
   - 2 rows in `evidence`: one for `PAYMENT` (`SUCCESS`), one for `INVENTORY` (`SUCCESS`).
   - 0 rows for `ORDER` (recorded in application logs as unavailable).
6. **Future Phase 3 Fusion:**
   - Phase 3 will see that Payment (reliability 0.95) and Inventory (reliability 0.85) both agree on `SUCCESS`.
   - The transaction can safely transition to `VERIFIED_SUCCESS`, resolving ambiguity without customer intervention.

---

## 10. What Phase 2 Deliberately Does NOT Do

To maintain clean phase boundaries, Phase 2 strictly avoids:
- **Fusion Engine**: No calculating combined transaction confidence.
- **Recency Decay**: No weighting evidence based on elapsed time.
- **Corroboration Bonus**: No boosting confidence when multiple sources agree.
- **Recovery Actions**: No making `VERIFY`, `RETRY`, `WAIT`, `COMPENSATE`, or `ESCALATE` decisions.
- **Resource Manager & Failure Injector**: Reserved for subsequent phases.

---

## 11. Spring Boot & JPA Annotations Explained

- `@Component`: Registers a class (like `EvidenceSourceRegistry`, `PaymentEvidenceSource`) as a Spring bean managed by the IoC container.
- `@Service`: Specialization of `@Component` indicating a business service (`EvidenceCollectorImpl`).
- `@Autowired`: Tells Spring which constructor to use for dependency injection (e.g., injecting all `List<EvidenceSource>` beans into the registry).
- `@Value("${...:default}")`: Injects externalized configuration properties with fallbacks (e.g., simulator service URLs).
- `@Entity` & `@Table(name = "...")`: Marks a class as a JPA entity mapped to a relational table.
- `@Id` & `@GeneratedValue(strategy = GenerationType.IDENTITY)`: Marks the primary key and maps PostgreSQL `BIGSERIAL` auto-incrementing columns.
- `@Enumerated(EnumType.STRING)`: Persists enum names as readable strings (e.g., `"SUCCESS"`) instead of ordinal integers.
- `@Transactional`: Wraps the database operations in a single atomic transaction that commits on success or rolls back on runtime exceptions.

---

## 12. Verification & Test Suite Summary

Phase 2 introduces unit and integration tests covering all requirements:

| Test Class | Tests | What it Proves |
|---|---|---|
| `EvidenceSourceRegistryTest` | 4 tests | Verifies source registration, duplicate source ID rejection, null handling, and unmodifiable collection view. |
| `SimulatorEvidenceSourceTest` | 5 tests | Verifies HTTP communication, JSON parsing, status mapping (`SUCCESS`, `FAILED`, `TIMEOUT`), exception handling on 500 errors, and reliability adjustments. |
| `EvidenceCollectorImplIT` | 3 tests | Verifies multi-source collection, persistence in `evidence` and `evidence_sources` in real Testcontainers PostgreSQL 16, and verifies that failing sources do not crash collection or create false failure rows. |
| `EvidenceCollectionEndpointIT` | 2 tests | Tests `POST /transactions/{id}/evidence/collect`: returns 200 with DTOs on success, returns 404 for nonexistent transactions. |

**Total Test Count:**
- Phase 0 (`taef-core`): 22 tests
- Phase 1 (`taef-server`): 10 tests
- Phase 2 (`taef-server`): 14 tests
- **Total:** **46 tests passing across all modules.**

---

## 13. Viva Preparation: What You Should Be Able to Explain

### Q1: What is the primary role of the Evidence Collector in TAEF?
> **Answer:** The Evidence Collector is TAEF's sensory interface to external systems. When a transaction enters an ambiguous state (such as `IN_DOUBT`), the Evidence Collector queries independent services (like Payment, Order, Inventory) to discover their localized state, standardizes the answers into core `Evidence` models, and persists them into PostgreSQL for later mathematical evaluation by the Fusion Engine.

### Q2: Why does TAEF separate Evidence Collection from the Fusion Engine?
> **Answer:** Separation of concerns. Evidence collection deals with I/O, network communication, timeouts, and persistence. The Fusion Engine is pure mathematical/algorithmic decision-making (Bayesian belief fusion, recency decay, corroboration bonuses). Decoupling them allows sources to be queried asynchronously and cached without coupling network instability to the core decision logic.

### Q3: How does the collector handle a service timeout or connection refusal?
> **Answer:** It logs the failure and continues querying the remaining sources. A network failure is an *absence of evidence*, not evidence of failure. The collector must never create a `ReportedState.FAILED` evidence record when a service cannot be contacted, because the transaction may have actually succeeded on that service before the network dropped.

### Q4: How does Spring Boot discover EvidenceSource implementations?
> **Answer:** Each source (`PaymentEvidenceSource`, etc.) is annotated with `@Component`. `EvidenceSourceRegistry` has an `@Autowired` constructor taking `List<EvidenceSource>`. Spring's IoC container automatically collects all beans implementing `com.taef.core.spi.EvidenceSource` and injects them into the registry upon application startup.

### Q5: What database tables are touched during evidence collection and why?
> **Answer:** `evidence_sources` and `evidence`. `evidence_sources` stores source metadata and reliability scores. `evidence` stores individual observations tied by foreign keys to `transactions.transaction_id` and `evidence_sources.source_id`. The collector ensures the source exists in `evidence_sources` before persisting the observation to prevent foreign key violations.
