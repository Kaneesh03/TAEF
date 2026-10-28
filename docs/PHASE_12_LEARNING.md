# TAEF Phase 12 — API-First Middleware Integration & Multi-Tenancy Architecture Guide

## 1. Executive Overview & Problem Statement

### 1.1 Transitioning from Single-Tenant Engine to API-First Recovery Middleware
Throughout Phases 1–11, TAEF developed the core trust-adaptive evidence fusion engine, deterministic transaction state machine, row-level PostgreSQL resource locking, stuck transaction detection, and e-commerce simulator integrations. However, TAEF operated as an internal, monolithic service without tenant boundaries:
1. **Zero Authentication:** Any HTTP client could query internal transaction tables or trigger state transitions.
2. **Single Shared Data Pool:** Transactions had no tenant ownership (`app_id`). All transactions resided in a single unpartitioned table.
3. **Admin Credential Confusion:** There was no separation between administrative operations (provisioning an external business application) and everyday tenant transaction recovery operations.
4. **Credential Leak Risks:** Many naive middleware designs store plain text API keys or print raw bearer tokens into application logs during debugging.

### 1.2 Phase 12.1 Solution: Cryptographic Multi-Tenancy & Bearer Authentication
Subplan 12.1 establishes the security, isolation, and provisioning foundation for TAEF as an independent middleware service:
- **Relational Multi-Tenant Schema (Flyway `V4__application_tenancy_and_participants.sql`):** Creates the `apps`, `api_keys`, and `participant_configs` tables, adds `app_id` to `transactions`, and backfills existing rows to `'default_app'` to ensure 100% backward compatibility.
- **Cryptographic Key Hashing (SHA-256):** Raw API keys (`taef_live_<40-hex>`) are displayed **exactly once** upon creation. The database stores strictly the 64-character SHA-256 hash. Even a total database dump cannot expose usable API keys.
- **Public API Authentication (`BearerAuthenticationFilter`):** Enforces `Authorization: Bearer <api-key>` on all public middleware routes (`/api/v1/**`). Computes the SHA-256 hash in real time, validates active status and expiration timestamps, establishes the `TenantContext`, and safely purges the context in a `finally` block.
- **Master Admin Isolation (`AdminSecurityGuard` & `AdminAppController`):** Administrative routes (`/api/v1/admin/**`) require a dedicated master secret (`TAEF_ADMIN_MASTER_KEY`). Constant-time comparison (`MessageDigest.isEqual`) prevents timing side-channel attacks. Ordinary tenant keys are strictly prohibited (HTTP 403 Forbidden).
- **Tenant Context Thread-Safety:** `TenantContext` provides ThreadLocal access during request handling, while background workers (`RecoveryWorker`) are designed to extract tenant identity directly from `TransactionEntity.appId`, avoiding ThreadLocal dependency.

---

## 2. Architecture & Data Flow

```mermaid
sequenceDiagram
    autonumber
    actor Admin as System Administrator
    actor Client as External Application (Tenant)
    participant Guard as AdminSecurityGuard
    participant Filter as BearerAuthenticationFilter
    participant Ctx as TenantContext
    participant AdminCtrl as AdminAppController
    participant Svc as AppProvisioningService
    participant Repo as ApiKeyRepository / DB

    rect rgb(240, 248, 255)
    Note over Admin,Repo: Stage 1: Administrative Provisioning
    Admin->>Guard: POST /api/v1/admin/apps (Bearer TAEF_ADMIN_MASTER_KEY)
    Guard->>Guard: Constant-Time Token Comparison
    Guard->>AdminCtrl: Authorized
    AdminCtrl->>Svc: provisionApp("StoreFront", "admin@store.com")
    Svc->>Svc: Generate Secure Random Key (taef_live_...) & SHA-256 Hash
    Svc->>Repo: Save AppEntity & ApiKeyEntity (Store Hash, Prefix)
    AdminCtrl-->>Admin: 201 Created (Raw Key returned ONCE)
    end

    rect rgb(255, 250, 240)
    Note over Client,Repo: Stage 2: Authenticated Tenant Request
    Client->>Filter: GET /api/v1/transactions/550e... (Authorization: Bearer taef_live_...)
    Filter->>Svc: Compute SHA-256(rawKey)
    Filter->>Repo: findByKeyHash(hash)
    Repo-->>Filter: ApiKeyEntity (appId="app_store_99", status=ACTIVE)
    Filter->>Ctx: setCurrentTenant("app_store_99")
    Filter->>Filter: filterChain.doFilter(request, response)
    Note over Filter: Downstream Controller executes within tenant scope
    Filter->>Ctx: clear() [inside finally block]
    Filter-->>Client: 200 OK (Tenant-Scoped Data)
    end
```

---

## 3. Database Schema & Migration Details (Flyway V4)

Flyway migration `V4__application_tenancy_and_participants.sql` introduces three new tables and augments the `transactions` table without breaking historical migrations V1–V3.

### 3.1 Entity Relationship Model

```
+------------------------------------+          +------------------------------------+
|               apps                 |          |              api_keys              |
+------------------------------------+          +------------------------------------+
| app_id      VARCHAR(50) [PK]       |<----+    | key_id      BIGSERIAL [PK]         |
| name        VARCHAR(100)           |     |    | app_id      VARCHAR(50) [FK -> apps|
| owner_email VARCHAR(255)           |     +--- | key_hash    VARCHAR(64) [UNIQUE]   |
| created_at  TIMESTAMP              |     |    | key_prefix  VARCHAR(16)            |
+------------------------------------+     |    | status      VARCHAR(20) [ACTIVE...] |
                                           |    | created_at  TIMESTAMP              |
                                           |    | expires_at  TIMESTAMP              |
                                           |    +------------------------------------+
                                           |
                                           |    +------------------------------------+
                                           |    |        participant_configs         |
                                           |    +------------------------------------+
                                           |    | config_id   BIGSERIAL [PK]         |
                                           +--- | app_id      VARCHAR(50) [FK -> apps|
                                           |    | participant_id VARCHAR(50)         |
                                           |    | base_url    VARCHAR(255)           |
                                           |    | status_query_path VARCHAR(255)     |
                                           |    | recovery_action_path VARCHAR(255)  |
                                           |    | supported_actions VARCHAR(255)     |
                                           |    | initial_reliability DOUBLE         |
                                           |    | timeout_ms  INT                    |
                                           |    +------------------------------------+
                                           |
+------------------------------------+     |
|            transactions            |     |
+------------------------------------+     |
| transaction_id UUID [PK]           |     |
| app_id         VARCHAR(50) [FK]----+-----+
| order_id       VARCHAR(100)        |
| current_state  VARCHAR(30)         |
| retry_count    INT                 |
| next_retry_at  TIMESTAMP           |
+------------------------------------+
```

### 3.2 Backward Compatibility Invariant
Existing transactions created during Phase 1–11 had no `app_id`. V4 executes:
```sql
INSERT INTO apps (app_id, name, owner_email)
VALUES ('default_app', 'Default Reference Tenant', 'admin@taef.local')
ON CONFLICT (app_id) DO NOTHING;

UPDATE transactions SET app_id = 'default_app' WHERE app_id IS NULL;
```
This guarantees that all existing tests, demonstrations, and repository queries continue to operate without null pointer exceptions or broken joins.

---

## 4. Key Security Invariants & Principles

### 4.1 Cryptographic Storage of API Keys
- **The Vulnerability:** Storing plain text API keys in the database creates a catastrophic vulnerability. A SQL injection or database backup leak exposes every client's credentials.
- **The Solution:** TAEF uses SHA-256 hashing.
  ```java
  MessageDigest digest = MessageDigest.getInstance("SHA-256");
  byte[] hashBytes = digest.digest(rawKey.trim().getBytes(StandardCharsets.UTF_8));
  String keyHash = HexFormat.of().formatHex(hashBytes);
  ```
- **Identification Prefix:** To allow operators to identify keys in audit logs without exposing the secret, keys are formatted as `taef_live_<40-hex>`. The database stores the prefix `taef_live_abcd` in `key_prefix`, while the secret remainder is irreversible.

### 4.2 Constant-Time Timing Attack Mitigation
- **The Vulnerability:** Standard string comparison (`String.equals()`) terminates on the first non-matching byte. An attacker measuring HTTP response latency down to microseconds can guess the administrative master key byte-by-byte.
- **The Solution:** `AdminSecurityGuard` uses `MessageDigest.isEqual()`:
  ```java
  byte[] expected = masterKey.getBytes(StandardCharsets.UTF_8);
  byte[] actual = providedKey.getBytes(StandardCharsets.UTF_8);
  return MessageDigest.isEqual(expected, actual);
  ```
  `MessageDigest.isEqual` always compares every byte regardless of where a mismatch occurs, neutralizing timing side channels.

### 4.3 Guaranteed Context Cleanup
- In high-throughput Spring Boot applications, threads from the Tomcat thread pool are reused across requests. If a `ThreadLocal` is not purged, Request B could inherit Request A's authenticated tenant!
- `BearerAuthenticationFilter` enforces strict cleanup via a `try-finally` block:
  ```java
  TenantContext.setCurrentTenant(apiKey.getAppId());
  try {
      filterChain.doFilter(request, response);
  } finally {
      TenantContext.clear(); // Guaranteed execution even on runtime exceptions
  }
  ```

---

## 5. Verification & Test Suite Summary

With Subplan 12.1 complete, 20 new comprehensive automated tests have been added across 4 test suites:

| Test Suite | Tests | Verification Focus |
| :--- | :---: | :--- |
| `BearerAuthenticationFilterTest` | 7 | Missing header (401), non-Bearer header (401), unknown key hash (401), revoked key (401), expired key (401), valid key sets & clears `TenantContext`, excluded routes bypass filter |
| `AdminSecurityGuardTest` | 3 | Valid master key (true), invalid master key (false), missing/malformed header (false) |
| `AppProvisioningServiceTest` | 4 | Provisioning creates entities & returns raw key, immediate rotation revokes old key, grace-period rotation sets expiration timestamp, single key revocation |
| `AdminAppControllerTest` | 6 | Unauthorized provisioning (403), authorized provisioning (201), blank input validation (400), key rotation (200), key revocation (200), list apps (200) |

**Overall Test Suite Status:**
- `taef-core`: 93 passed (0 failures)
- `taef-server`: 63 passed (0 failures) — grew from 43 to 63 unit tests
- `taef-simulator`: 25 passed (0 failures)
- **Total Standard Build Tests:** **181 passing tests (100% pass rate, 0 regressions)**.

---

## 6. Viva Interview Questions & Answers

### Q1: Why do we store a hash of the API key instead of encrypting it with AES?
**Answer:** Encryption is **reversible** (two-way), requiring a decryption key that must be stored on the server. If an attacker breaches the server or configuration, they can decrypt all API keys. **Hashing** is a **one-way mathematical function** (SHA-256). The original key cannot be recovered from the hash. When a client authenticates, we hash their incoming key and compare hashes. This follows the principle of least privilege: the server never needs to know the original key after generation.

### Q2: What is a timing attack, and how does TAEF protect against it?
**Answer:** A timing attack is a side-channel attack where an adversary measures the exact time a server takes to reject a credential. Standard string comparison (`equals()`) exits immediately on the first mismatched character (e.g., comparing "secret" vs "wrong" exits at index 0, taking ~5ns, but "secret" vs "secrex" exits at index 5, taking ~15ns). An attacker can exploit this difference to determine the secret character by character. TAEF uses `MessageDigest.isEqual()`, which executes in **constant time** by always checking all bytes regardless of mismatches.

### Q3: Why must `TenantContext.clear()` be called in a `finally` block?
**Answer:** In Java web servers like Tomcat, request threads are pooled and reused to save CPU overhead. If an exception occurs in a controller or service and `TenantContext` is not cleared, the thread returns to the pool with the previous user's `appId` still attached. A subsequent request assigned to that thread could inherit the previous tenant's identity, leading to severe cross-tenant data leaks. The `finally` block guarantees that the `ThreadLocal` is cleaned up even if an unhandled exception or error occurs.

### Q4: Why shouldn't background workers rely on `TenantContext`?
**Answer:** `TenantContext` is tied to an incoming HTTP request via `ThreadLocal`. Background daemon processes (such as `RecoveryWorker` or `StuckTransactionDetector`) run on scheduled background threads without any HTTP request or incoming headers. If background workers attempted to read `TenantContext`, it would be null. Instead, background workers extract tenant ownership directly from persisted database entities (`transactionEntity.getAppId()`), ensuring complete independence from web request lifecycles.

---

## 7. Plan 12.2: Versioned Public REST API & State Machine Protection

### 7.1 Architecture & Problem Statement
In an unmanaged distributed architecture, client applications often attempt to manage transaction state transitions directly (e.g. sending commands like `set_status = COMPLETED`). In distributed transaction recovery, **allowing external callers to directly dictate terminal states is catastrophic**:
1. **False Completion:** A client experiencing a partial failure might erroneously transition a transaction to `COMPLETED` when a payment provider never captured funds.
2. **Resource Inconsistencies:** If an external client prematurely forces a state transition, internal row locks and participant reservations fall out of sync.
3. **Information Disclosure:** If a client requests `GET /transactions/550e...` belonging to another company and receives `403 Forbidden`, the client learns that the transaction exists. An attacker can enumerate UUIDs or reference IDs.

### 7.2 Solution: Encapsulated State Triggers & Information Hiding
Subplan 12.2 establishes `/api/v1/transactions` with strict encapsulation:
- **No Direct Transition Endpoint:** The public API exposes zero endpoints for arbitrary state transitions. The internal `/transactions/{id}/transition` endpoint is strictly sequestered from public callers.
- **Business-Lifecycle Reporting (`/ambiguous`):** External applications report observed anomalies via `POST /api/v1/transactions/{id}/ambiguous`. This safely transitions a `RUNNING` transaction to `IN_DOUBT` and engages TAEF's evidence fusion engine.
- **On-Demand Recovery Trigger (`/recovery/trigger`):** Clients can trigger immediate evaluation without waiting for background worker scheduled intervals.
- **404 Information Hiding:** Every query filters by `findByTransactionIdAndAppId(uuid, tenantId)`. If Tenant A attempts to access Tenant B's transaction, the API returns `404 Not Found`.

### 7.3 Data Flow Sequence

```mermaid
sequenceDiagram
    autonumber
    actor Client as External Application (Tenant A)
    participant API as TransactionV1Controller
    participant Repo as TransactionRepository
    participant Engine as AutonomousRecoveryPipeline

    Note over Client,API: 1. Registration
    Client->>API: POST /api/v1/transactions (orderId: "ORD-991")
    API->>Repo: Save Transaction (appId="app_A", state=RUNNING)
    API-->>Client: 201 Created (txId: 550e..., state: RUNNING)

    Note over Client,API: 2. Timeout Reporting
    Client->>API: POST /api/v1/transactions/550e.../ambiguous (reason: "504 Gateway Timeout")
    API->>Repo: findByTransactionIdAndAppId(550e..., "app_A")
    API->>Repo: Transition state RUNNING -> IN_DOUBT
    API-->>Client: 202 Accepted (recoveryScheduled: true)

    Note over Client,API: 3. On-Demand Recovery Evaluation
    Client->>API: POST /api/v1/transactions/550e.../recovery/trigger
    API->>Repo: findByTransactionIdAndAppId(550e..., "app_A")
    API->>Engine: processTransaction(550e...)
    Engine-->>API: RecoveryPipelineResult (finalState: COMPLETED)
    API-->>Client: 200 OK (Recovery Result)
```

### 7.4 Viva Interview Questions & Answers (Plan 12.2)

#### Q5: Why does TAEF return HTTP 404 instead of HTTP 403 when Tenant A requests Tenant B's transaction?
**Answer:** This is the security design principle of **Information Hiding**. If the server returned `403 Forbidden`, it would confirm to the caller that the transaction ID exists in the system and belongs to someone else. By returning `404 Not Found`, the server reveals nothing about the existence or validity of the resource to unauthorized callers, neutralizing enumeration and probing attacks.

#### Q6: Why doesn't the public API allow an external application to transition a transaction to COMPLETED?
**Answer:** TAEF is an **autonomous trust and recovery engine**, not merely a database record store. A state of `COMPLETED` represents a mathematically and empirically verified fact that all participants committed. If external clients could force `COMPLETED`, a buggy or malicious client could mark an unpaid order as paid. Transitions to `COMPLETED` or `COMPENSATED` must occur strictly through evidence fusion and verified recovery orchestration.

---

## 8. Dynamic Participant Adapters & SSRF Protection Engine (Plan 12.3)

### 8.1 The Server-Side Request Forgery (SSRF) Threat Model

When TAEF functions as an enterprise recovery middleware, different applications (e.g. e-commerce stores, flight booking platforms) dynamically register the web addresses of their downstream participants (such as payment gateways, warehouse inventory APIs, or shipping partners):

```
Client App registers participant -> Base URL: "http://169.254.169.254/latest/meta-data"
```

If TAEF naively executes HTTP queries against any URL supplied by a tenant, an attacker could supply internal or loopback addresses. Because TAEF runs inside the cloud infrastructure with internal network privileges, TAEF could be tricked into querying sensitive internal servers on behalf of the attacker. This vulnerability is called **Server-Side Request Forgery (SSRF)**.

#### Critical SSRF Attack Vectors Mitigated:
1. **Cloud Instance Metadata Service (IMDS) Theft:**
   - In AWS, GCP, Azure, and DigitalOcean, virtual machines access cloud credentials and IAM tokens by querying the non-routable link-local address `http://169.254.169.254`. An attacker who forces TAEF to fetch this URL could steal AWS temporary session keys and take over cloud infrastructure.
2. **Internal Network Probing (RFC 1918):**
   - Attackers could configure participant URLs targeting private corporate subnets (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`) to port-scan internal databases, Redis instances, or admin dashboards not exposed to the public internet.
3. **Localhost Daemon Attacks (127.0.0.1, ::1):**
   - Querying `http://127.0.0.1:8080/` or local management ports (e.g. Docker daemon socket, internal actuators).
4. **DNS Rebinding Attacks:**
   - An attacker creates a domain name `attacker.com` that initially resolves to an innocent public IP (e.g. `93.184.216.34`) during validation, but has a very low TTL (1 second). When TAEF actually executes the HTTP request, the domain resolves to `169.254.169.254` or `127.0.0.1`. TAEF resolves the hostname to all IP addresses and evaluates the actual IP addresses to thwart this.

---

### 8.2 Defense-in-Depth Architecture: SSRFProtectionEngine

TAEF implements a multi-stage validation engine in [SSRFProtectionEngine.java](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/security/SSRFProtectionEngine.java):

```mermaid
graph TD
    A[Incoming Participant URL] --> B[Parse Protocol Scheme]
    B -- Non-HTTP/HTTPS e.g. file://, ftp:// --> C[REJECT 400 Bad Request]
    B -- HTTPS or HTTP Allowed --> D[Inspect Hostname & Known Blocklist]
    D -- Host matches localhost, *.internal, metadata.google.internal --> C
    D -- Host passes --> E[DNS Resolution: InetAddress.getAllByName]
    E -- Check Each Resolved IP --> F{IP Analysis}
    F -- Loopback: 127.0.0.0/8, ::1 --> C
    F -- Link-Local: 169.254.0.0/16, fe80::/10 --> C
    F -- Private RFC 1918: 10.x, 172.16-31.x, 192.168.x --> C
    F -- Cloud Metadata Literal: 169.254.169.254 --> C
    F -- Multicast: 224.0.0.0/4 --> C
    F -- Public Routable IP --> G[ACCEPT: Save Participant Configuration]
```

#### IP Conversion Nuance:
During development, we discovered that `InetAddress.isLoopbackAddress()` must be checked **prior** to any IPv4-mapped transformations. Java's `isIPv4CompatibleAddress()` considers `::1` compatible with `0.0.0.1` because the first 96 bits are zero; if transformed to IPv4 `0.0.0.1`, loopback checks would fail. By verifying `isLoopbackAddress()` directly on the `InetAddress`, both IPv4 loopback (`127.0.0.1`) and IPv6 loopback (`::1`) are caught deterministically.

---

### 8.3 Contract-Driven Dynamic Participant Adapters

Rather than compiling separate Java classes for every new participant, TAEF provides dynamic adapter resolution:

1. **JPA Entity [ParticipantConfigEntity.java](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/participant/ParticipantConfigEntity.java):**
   - Maps to `participant_configs` table.
   - Stores `app_id`, `participant_id`, `base_url`, `status_query_path`, `recovery_action_path`, `supported_actions`, `initial_reliability`, and `timeout_ms`.
2. **Adapter Implementation [DynamicParticipantEvidenceSource.java](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/evidence/source/DynamicParticipantEvidenceSource.java):**
   - Implements `com.taef.core.spi.EvidenceSource`.
   - Safely queries remote REST endpoints: `GET {base_url}{status_query_path}`.
   - Translates remote statuses (`CONFIRMED`, `COMMITTED`, `SUCCESS`) to `ReportedState.SUCCESS`, and (`CANCELLED`, `FAILED`, `ABORTED`) to `ReportedState.FAILED`.
   - Adjusts dynamic reliability (+0.02 on verified truth, -0.05 on error) clamped between `0.0` and `1.0`.
3. **Tenant Resolver [TenantParticipantRegistry.java](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/participant/TenantParticipantRegistry.java):**
   - When evidence collection runs for a transaction, reads `transaction.appId`.
   - Resolves participant adapters configured for that specific tenant.
   - If no custom adapters are configured for `default_app`, falls back gracefully to the built-in simulator adapters for 100% backward compatibility.

---

### 8.4 Viva Interview Questions & Answers (Plan 12.3)

#### Q7: What is SSRF and why is it dangerous in distributed recovery middleware?
**Answer:** SSRF (Server-Side Request Forgery) occurs when a web server can be induced by user input to make HTTP requests to an arbitrary domain of the attacker's choosing. In recovery middleware like TAEF, external clients configure URLs for their microservices. If unvalidated, an attacker could supply `http://169.254.169.254/latest/meta-data` to steal AWS instance IAM credentials or `http://10.0.0.5:5432` to attack internal database servers.

#### Q8: How does TAEF protect against DNS rebinding attacks?
**Answer:** In a DNS rebinding attack, an attacker configures an authoritative DNS server to return an allowed public IP address during validation, and moments later return `127.0.0.1` or `169.254.169.254`. TAEF thwarts this by performing explicit DNS resolution via `InetAddress.getAllByName(host)` and validating every resolved IP address against loopback, private subnets (RFC 1918), and link-local ranges before approving the configuration.

---

## 9. Safe Recovery Action Dispatch, Idempotency & Worker Decoupling (Plan 12.4)

### 9.1 The Problem of Remote Execution Over Unreliable Networks

Once TAEF's mathematical evidence fusion engine reaches a recovery verdict (`VERIFY_SUCCESS` &rarr; `COMMIT`, or `VERIFY_FAILURE` &rarr; `ROLLBACK`), the engine must notify external participants (e.g., Payment Gateway, Warehouse Inventory, Shipping Service) to reconcile their local state.

However, distributed networks are inherently unreliable:
- An HTTP `POST /cancel` call may reach the payment gateway and process the cancellation, but the TCP connection may drop before the HTTP 200 response reaches TAEF.
- If TAEF assumes the call failed and retries, a naive participant might charge or refund twice!

This requires the canonical distributed systems pattern: **At-Least-Once Delivery + Idempotent Processing**.

```
[TAEF Recovery Dispatcher] --(POST /cancel + Idempotency-Key)--> [Participant Service]
         ^                                                             |
         |------------------(Re-send same Key on timeout)--------------|
```

---

### 9.2 Stable Deterministic Idempotency Keys

TAEF enforces a stable, deterministic idempotency key format implemented in [ParticipantRecoveryDispatcher.java](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/recovery/ParticipantRecoveryDispatcher.java):

$$\text{IdempotencyKey} = \text{"taef-rec-" } + \text{appId} + \text{"-"} + \text{transactionId} + \text{"-"} + \text{participantId} + \text{"-"} + \text{action}$$

Example:
`taef-rec-ecommerce_store-550e8400-e29b-41d4-a716-446655440000-payment_gateway-cancel`

#### Why is this formula powerful?
1. **Zero Randomness / Stable Across Retries:** Unlike generating a random UUID on each attempt (`UUID.randomUUID()`), this key is purely functional. If TAEF retries the recovery action 10 times due to network drops, all 10 HTTP requests carry the **exact same key**.
2. **Multi-Tenant & Participant Scoped:** Includes `appId` and `participantId` to ensure no two tenants or participants can ever collide on keys.
3. **Dual Transmission:** The key is sent both as an HTTP header (`Idempotency-Key`) and inside the JSON request body, allowing standard HTTP gateways and application handlers to deduplicate seamlessly.

---

### 9.3 Contract Validation vs. Blind Execution

A dangerous architectural flaw in many recovery engines is **blind execution**: sending whatever action seems logical without verifying whether the participant can handle it.

TAEF strictly validates every action against the participant's declared contract in [ParticipantConfigEntity.java](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/participant/ParticipantConfigEntity.java):
1. **Decision Mapping:**
   - `VERIFY_SUCCESS` &rarr; Requires `CONFIRM`.
   - `VERIFY_FAILURE` &rarr; Evaluates `CANCEL`, falling back to `COMPENSATE`.
   - `WAIT` or `MANUAL_ESCALATION` &rarr; Skips participant dispatch entirely.
2. **Contract Guard:**
   - Before dispatching, TAEF checks `config.supportsAction(action)`.
   - If a participant only supports `CANCEL` and TAEF decides `VERIFY_SUCCESS` (needs `CONFIRM`), TAEF does **not** make an invalid HTTP call. It logs a contract violation warning and records a failed validation result (`HTTP 400`).
3. **Optional Recovery Endpoints:**
   - If a participant only serves as a read-only evidence reporter and has no `recoveryActionPath` configured, TAEF gracefully marks the action as `SKIPPED` (`HTTP 204`) rather than failing the recovery pipeline.

---

### 9.4 Background Worker Decoupling (ThreadLocal Hazards)

In modern web frameworks like Spring Boot, request-scoped data (like the authenticated tenant in `TenantContext`) is stored in `ThreadLocal` variables tied to the incoming HTTP request thread.

#### The Hazard:
Background worker daemons—such as [RecoveryWorker.java](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/engine/RecoveryWorker.java) and [AutonomousRecoveryPipeline.java](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/engine/AutonomousRecoveryPipeline.java)—run on scheduled background thread pools (`@Scheduled`).
- If background workers tried to read `TenantContext.getCurrentTenant()`, they would read `null` (or worse, stale data left behind by a recycled thread!).

#### The Architectural Solution:
TAEF enforces **complete worker decoupling**:
- All background pipeline methods accept explicit parameters (`appId`, `transactionId`).
- `AutonomousRecoveryPipeline` reads the true tenant owner directly from the database record: `transactionEntity.getAppId()`.
- ThreadLocal state remains strictly isolated to HTTP controller threads, preventing thread-pool cross-contamination.

---

### 9.5 Viva Interview Questions & Answers (Plan 12.4)

#### Q9: Why must idempotency keys be deterministic rather than random UUIDs?
**Answer:** If an idempotency key were generated as a random UUID on every dispatch attempt, retrying a timed-out HTTP request would send a new key. The downstream participant would treat the retry as a brand-new operation instead of a replay, potentially causing double charges or double refunds. A deterministic key derived from `(appId, transactionId, participantId, action)` guarantees identical keys across retries, enabling the participant to safely deduplicate.

#### Q10: Why shouldn't background recovery daemons rely on ThreadLocal tenant contexts?
**Answer:** `ThreadLocal` variables are bound to the specific thread executing an HTTP request. Background recovery workers run on separate scheduled worker thread pools where no HTTP request exists. Relying on `ThreadLocal` in background workers causes `NullPointerException`s or, worse, thread-pool pollution where a thread reuses a previous tenant's credentials. Passing `appId` explicitly from the persisted `TransactionEntity` guarantees safety and thread independence.

---

## 10. Reference Client Integration, Standalone SDK & End-to-End Verification (Plan 12.5)

### 10.1 Independent Middleware Architecture vs. Embedded Library

In distributed systems design, there is a fundamental architectural distinction between an **embedded library** and an **independent middleware service**:

| Characteristic | Embedded Library Pattern | Independent Middleware Service (TAEF Phase 12) |
| :--- | :--- | :--- |
| **Deployment** | Packaged into every microservice JAR/binary. | Deployed as an autonomous, central service. |
| **State & Persistence** | Fragmented across each application's database. | Centralized, durable audit trail & evidence fusion store. |
| **Language Agnostic** | Limited to services written in the same language (Java). | Any language/stack (Node.js, Go, Python, Java) via REST. |
| **Upgrade Lifecycle** | Every application must recompile and redeploy. | TAEF upgrades, tuning, and heuristics improve without touching apps. |
| **Security & Auditing** | Dispersed audit logs; no unified compliance view. | Centralized tenant access control, SHA-256 keys, and audit history. |

#### Business Data Ownership:
The external application (such as an e-commerce storefront, flight booking portal, or banking core) **retains 100% ownership** of its business entities (e.g., `OrderEntity`, `CustomerEntity`, `InventoryEntity`). TAEF does **not** insert or update rows in external business tables directly. Instead, TAEF coordinates recovery strictly through registered participant adapter contracts.

---

### 10.2 Standalone Client SDK (`TaefMiddlewareClient`)

To enable seamless integration for Java-based client applications without forcing heavy dependencies like Spring Framework, TAEF provides a lightweight, framework-agnostic client SDK: [TaefMiddlewareClient.java](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/client/TaefMiddlewareClient.java).

```mermaid
classDiagram
    class TaefMiddlewareClient {
        -String baseUrl
        -String apiKey
        -HttpClient httpClient
        -ObjectMapper objectMapper
        +registerTransaction(UUID, String, Long) CreateTransactionV1Response
        +reportAmbiguous(UUID, String, Long) ReportAmbiguousV1Response
        +registerParticipant(String, String, String, String, List, Double, Integer) RegisterParticipantV1Response
        +getTransaction(UUID) TransactionDetailsV1Response
        +getAuditHistory(UUID) List~AuditEventV1Response~
    }
    class TaefClientException {
        -int statusCode
        -String responseBody
        -String endpoint
        +getStatusCode() int
        +getResponseBody() String
    }
    TaefMiddlewareClient ..> TaefClientException : throws on non-2xx
```

#### Key Capabilities:
1. **Standard `java.net.http.HttpClient`:** Zero third-party HTTP client libraries required; runs on any standard Java 17+ runtime.
2. **Automated Header Injection:** Every outgoing request automatically includes `Authorization: Bearer <apiKey>` and `Content-Type: application/json`.
3. **Structured Error Handling:** When TAEF responds with an error (e.g., 400 Bad Request, 401 Unauthorized, 404 Not Found), the SDK wraps the response into a structured [TaefClientException.java](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/client/TaefClientException.java) capturing the HTTP status code, URL, and error message.

---

### 10.3 Reference Integration: `CheckoutCoordinatorService`

[CheckoutCoordinatorService.java](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/ecommerce/service/CheckoutCoordinatorService.java) demonstrates how a real-world e-commerce checkout flow integrates with TAEF:

```mermaid
sequenceDiagram
    autonumber
    actor Shopper as Customer Browser
    actor Store as E-Commerce Storefront
    participant TAEF as TAEF Middleware
    participant Payment as Downstream Payment Gateway
    participant Recovery as TAEF Autonomous Pipeline

    Shopper->>Store: POST /api/checkout (Cart, Amount)
    Store->>Store: Create OrderEntity (status=PENDING)
    Store->>TAEF: POST /api/v1/transactions (Register Transaction)
    TAEF-->>Store: 201 Created (status=RUNNING)

    Store->>Payment: POST /charges (Charge $150.00)
    Note over Store,Payment: Network Timeout / Drop Occurs!
    Payment--xStore: java.net.SocketTimeoutException

    Note over Store: Critical Architecture Decision:<br/>DO NOT assume failure or success!
    Store->>TAEF: POST /api/v1/transactions/{id}/ambiguous (Report Ambiguity)
    TAEF-->>Store: 200 OK (status=AMBIGUOUS)
    Store->>Store: Update OrderEntity (status=PENDING_RECOVERY)
    Store-->>Shopper: 202 Accepted ("Order received, verifying payment...")

    Note over TAEF,Recovery: Autonomous Recovery Pipeline
    Recovery->>Payment: GET /status (Collect Evidence)
    Payment-->>Recovery: 200 OK (status=COMMITTED)
    Recovery->>Recovery: Bayesian Fusion -> Confidence 0.98 -> VERIFY_SUCCESS
    Recovery->>TAEF: Transition Transaction to COMMITTED
    TAEF->>Store: Webhook / Store Polls: Order marked COMPLETED!
```

#### The Golden Rule of Distributed Recovery:
> When an RPC or HTTP call to a downstream financial or critical participant times out, **never assume failure and never assume success**. Report the transaction as **AMBIGUOUS** to TAEF. TAEF's trust-adaptive Bayesian engine queries multiple independent evidence sources to discover the true ground truth.

---

### 10.4 Viva Interview Questions & Answers (Plan 12.5)

#### Q11: Why shouldn't an e-commerce microservice embed TAEF as an in-process library?
**Answer:** Embedding the recovery engine directly into every microservice tightly couples the recovery logic, database schemas, and background worker threads to that application. If three microservices embed TAEF, each runs independent recovery workers and manages isolated database tables, losing a centralized, cross-service audit trail. Operating TAEF as an independent middleware service allows heterogeneous services (Java, Node.js, Python) to register transactions, offload ambiguity resolution, and benefit from unified audit and recovery policies.

#### Q12: What should an e-commerce service do when a payment gateway call times out?
**Answer:** A naive service might immediately refund the user or mark the order failed. However, if the payment gateway actually processed the transaction before the timeout, failing the order results in charging the customer without delivering the product. Instead, the service must report the transaction as `AMBIGUOUS` to TAEF and set the order to `PENDING_RECOVERY`. TAEF safely polls the payment gateway and secondary sources, fuses the evidence, and coordinates either a confirmation or idempotent cancellation.

#### Q13: How does `TaefMiddlewareClient` ensure reliable error handling without tying external clients to Spring?
**Answer:** `TaefMiddlewareClient` uses standard Java 11/17 `java.net.http.HttpClient` and Jackson `ObjectMapper`. When an HTTP response code is outside the 2xx range ($$\ge 300$$), it reads the error response body and throws a custom `TaefClientException` containing the HTTP status code, request URL, and server error payload. This provides detailed diagnostics while keeping the client lightweight and zero-dependency for non-Spring microservices.




