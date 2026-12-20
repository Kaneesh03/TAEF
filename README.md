# TAEF — Trust-Adaptive Evidence Fusion Engine for Distributed Transaction Recovery

[Phase 24 · Transaction flow, replay and recovery analytics](docs/review/PHASE_24.md)

[Phase 23.1 · Live monitoring and the optional Fault Injection Lab](docs/review/PHASE_23_1.md)

[Phase 23 · Operator review and evidence-based resolution](docs/review/PHASE_23.md)

[Phase 22 · Supabase persistence, recovery and demo reset](docs/review/PHASE_22.md)

[Phase 21 · Configure Razorpay Test Mode and verify payment recovery](docs/review/PHASE_21.md)

[Phase 20 · Shop in Nexa and control recovery scenarios from TAEF](docs/review/PHASE_20.md)

[Phase 18 · Run the Nexa checkout and payment recovery demo](docs/review/PHASE_18.md)

A multi-module Java 25 / Gradle (Groovy DSL) distributed transaction assurance and recovery framework with trust-weighted evidence fusion, dynamic participant adapter contracts, SSRF protections, and an independent monitoring dashboard.

---

## Run a local recovery demonstration

**Database update.** Existing databases need [V7](taef-server/src/main/resources/db/migration/V7__checkout_authorities.sql) followed by [V8](taef-server/src/main/resources/db/migration/V8__recovery_delivery.sql). The disposable runner applies both automatically. See the [checkout authority rules](docs/review/PHASE_16.md) and [delivery contract and restart demonstration](docs/review/PHASE_17.md).

With JAVA_HOME set, Node 22+ and PostgreSQL 16 tools installed, run these commands from PowerShell.

```powershell
.\gradlew.bat baselineClasspath
node scripts/recovery-baseline.mjs 1 1 --demo-worker
```

The payment simulator records success and returns HTTP 504. Watch the worker recover the transaction using three HTTP observations and verify the reservation in a temporary local database. No real payment is made. See the [baseline guide](docs/review/BASELINE.md) for setup, scenarios and performance results.

## Architecture & Module Overview

The engine reports both relative support and a [strength-bounded decision score](docs/review/PHASE_15.md). A lone source rated 0.10 can hold all the support for SUCCESS while contributing at most 0.10 confidence.

```
                          ┌────────────────────────┐
                          │   Nexa E-Commerce      │ (External Storefront)
                          │      (Port 3000)       │
                          └───────────┬────────────┘
                                      │ REST API (Bearer auth)
                                      ▼
┌────────────────────────┐       ┌────────────────────────┐       ┌────────────────────────┐
│     taef-dashboard     │◄─────►│      taef-server       │◄─────►│     taef-simulator     │
│   (Vite / Port 8082)   │ REST  │ (Spring Boot / Port 8080) REST │  (Mock Participants)   │
└────────────────────────┘       └───────────┬────────────┘       │  • Payment: Port 8081  │
                                             │                    │  • Inventory: Port 8083│
                                             ▼                    │  • Order: Port 8084    │
                                 ┌────────────────────────┐       └────────────────────────┘
                                 │   Supabase Postgres    │ (No Docker required)
                                 │      (Port 5432)       │
                                 └────────────────────────┘
```

| Module | Technology | Port | Purpose |
|---|---|---|---|
| **taef-core** | Pure Java 25 (Java 21 target) | N/A | Domain models, weighted evidence scoring with time decay and corroboration (`TrustAdaptiveFusionEngine`), adaptive reliability updates (`ReliabilityUpdater`), state transition validation (`StateTransitionValidator`), and SPI interfaces. Zero web or Spring dependencies. |
| **taef-server** | Spring Boot 3.3.2 | `8080` | Core transaction assurance engine, REST APIs (`/api/v1/**`), PostgreSQL JPA persistence, dynamic participant adapter dispatcher with SSRF guard, autonomous recovery worker, and metrics registry. |
| **taef-simulator** | Spring Boot 3.3.2 | `8081`, `8083`, `8084` | Simulated participant microservices for end-to-end recovery testing: Payment service on `8081`, Inventory service on `8083`, Order service on `8084`. |
| **taef-dashboard** | React 19 + TypeScript + Vite | `8082` | Standalone multi-tenant monitoring dashboard. Provides real-time transaction overview, searchable transaction table, evidence fusion inspection drawer, participant health status, and chronological audit timelines. |

---

## Prerequisites

- **Java 25+** (tested with Oracle JDK 25; source/target compatibility set to Java 21)
- **Node.js 20+** (for `taef-dashboard`)
- **Gradle 9.7.1** (provided via the included wrapper `gradlew` / `gradlew.bat`)
- **PostgreSQL Database** (hosted on Supabase or local instance; no Docker daemon required)

---

## Environment Variables

Configure the following environment variables prior to running `taef-server`:

| Variable | Required | Description |
|---|---|---|
| `SPRING_DATASOURCE_URL` | Yes | PostgreSQL JDBC connection URL (e.g. `jdbc:postgresql://<host>:5432/<db>?sslmode=require&tcpKeepAlive=true`). |
| `SPRING_DATASOURCE_USERNAME` | Yes | PostgreSQL username (e.g. `postgres.<project-ref>`). |
| `SPRING_DATASOURCE_PASSWORD` | Yes | PostgreSQL user password. |
| `TAEF_ADMIN_MASTER_KEY` | Conditional | Master admin credential for tenant provisioning and administrative endpoints. In active Spring `dev` profile, a random 32-byte key is auto-generated at startup if left blank; in production, startup throws `IllegalStateException` if unset. |
| `TAEF_DEMO_ENABLED` | No | Feature flag to enable demonstration endpoints (`/demo/scenarios/*`). Default: `false`. |
| `TAEF_RECOVERY_WORKER_ENABLED`| No | Enables background autonomous recovery sweeps. Default: `false`. |
| `TAEF_SSRF_ALLOW_LOOPBACK` | No | Allows loopback URLs (`localhost`, `127.0.0.1`) for participant endpoints in local development. Default: `false`. |

---

## Database Migrations (Source-of-Truth Rule)

Flyway auto-migration at boot is **disabled** (`spring.flyway.enabled: false`) to safeguard managed database infrastructure. All database migrations are applied manually by the administrator.

### Canonical Migration Rule:
1. **Write the Flyway migration first**: Always author the SQL migration file in `taef-server/src/main/resources/db/migration/V<N>__<description>.sql`.
2. **Mirror to Supabase**: Copy the exact idempotent SQL into `supabase/migrations/<timestamp>_<description>.sql`.
3. **Idempotence**: All migrations must be idempotent using `IF NOT EXISTS` or PostgreSQL `DO $$ BEGIN ... END $$;` blocks.
4. **Never run automated destructive commands**: Never execute automated `supabase db push` or unverified migration commands against live production databases.

See [docs/MIGRATIONS.md](docs/MIGRATIONS.md) for verification queries and detailed guidelines.

---

## Running Automated Tests

Run the standard test suite across all modules using the Gradle wrapper:

```powershell
# Windows PowerShell
.\gradlew.bat test

# Linux / macOS
./gradlew test
```

### Integration Tests (`*IT*`) Note:
Integration test classes matching `**/*IT*` utilize Testcontainers and require a running local Docker daemon. Because Docker is not assumed in CI/cloud environments, integration tests are **excluded by default** from the standard `test` task. They can be explicitly invoked when Docker is running via:

```powershell
.\gradlew.bat integrationTest
```

---

## Starting the System

### 1. Start Participant Simulator
Starts the simulated Payment (`8081`), Inventory (`8083`), and Order (`8084`) services:

```powershell
.\gradlew.bat :taef-simulator:bootRun
```

### 2. Start TAEF Server
Starts the core recovery middleware on port `8080`:

```powershell
.\gradlew.bat :taef-server:bootRun --args="--spring.datasource.url=jdbc:postgresql://127.0.0.1:5432/taef_db --spring.datasource.username=postgres --spring.datasource.password=postgres --taef.ssrf.allow-loopback=true --server.port=8080"
```

Verify middleware health:
```bash
curl http://localhost:8080/health
```

### 3. Start TAEF Monitoring Dashboard
Starts the standalone React monitor on port `8082`:

```powershell
cd taef-dashboard
npm install
npm run dev
```

Open your browser to `http://localhost:8082`. Authenticate using either:
- **Operator Mode**: Master admin credential (`TAEF_ADMIN_MASTER_KEY`).
- **Tenant Viewer Mode**: Application API key (e.g. `taef_live_...`).

---

## Demonstration Suite & Walkthrough

When `taef.demo.enabled` is `true`, automated scenarios can be executed via REST:

### 1. Execute a Scenario
```bash
# Available scenarios: transient-success, permanent-failure, conflicting-escalation, trust-learning
curl -X POST http://localhost:8080/demo/scenarios/transient-success
```

### 2. Inspect Chronological Audit Timeline
Retrieve the transaction timeline, derived fusion scores and reservation history.
```bash
curl http://localhost:8080/transactions/<transaction-id>/audit
```

### 3. Observability & Diagnostics
Inspect runtime metrics, lease status, and recovery worker health:
```bash
# Recovery metrics registry (in-doubt counts, success/failure rates, fusion latencies)
curl http://localhost:8080/diagnostics/metrics

# Recovery worker daemon status
curl http://localhost:8080/diagnostics/worker

# Active resource leases
curl http://localhost:8080/diagnostics/leases
```
