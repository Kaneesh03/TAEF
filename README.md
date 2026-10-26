# TAEF — Transaction Assurance Engine Framework

A multi-module Java 21 / Gradle (Kotlin DSL) project implementing a distributed
transaction assurance framework with evidence fusion and state-machine-driven recovery.

---

## Module Overview

| Module | Purpose |
|---|---|
| **taef-core** | Pure Java library. Contains the domain model (`TransactionState`, `Evidence`, `FusionResult`, …), SPI interfaces (`EvidenceSource`), and engine interfaces (`TransactionCoordinator`, `EvidenceCollector`, `FusionEngine`, `ResourceManager`). Also contains `StateTransitionValidator` — the single source of truth for legal state transitions. No Spring, no web framework. |
| **taef-server** | Spring Boot 3 application (port 8080). Depends on `taef-core`. Owns the PostgreSQL schema (managed via Flyway), REST endpoints, and will host all business logic in later phases. Phase 0 exposes only `GET /health`. |
| **taef-simulator** | Spring Boot 3 application. Exposes three in-memory fake services on **three separate ports** for integration testing: Payment (8081), Order (8082), Inventory (8083). Each service supports `GET /{service}/{id}/status` and `PUT /{service}/{id}/status?value=SUCCESS\|FAILED\|TIMEOUT`. |

---

## Prerequisites

- **Java 21+** (tested with JDK 25.0.1 — any JDK 21 or later works)
- **Gradle** — provided via the included wrapper (`gradlew.bat` / `gradlew`). **No local Gradle install needed.**
- **Supabase Account / Project** (`xdpwxbywobypaazjsxtf`)

> **Windows note:** If `JAVA_HOME` points to an invalid path, set it before running the wrapper:
> ```powershell
> $env:JAVA_HOME = "C:\Program Files\Java\jdk-25"   # adjust to your actual JDK path
> .\gradlew.bat <task>
> ```
> The `gradle.properties` file already configures the JVM to use the Windows native certificate store
> so Maven Central downloads work without SSL errors.

---

## 1 — Database Configuration (Supabase)

TAEF connects directly to managed PostgreSQL hosted on Supabase (project ref: `xdpwxbywobypaazjsxtf`).
Set your database password via environment variable:

```powershell
$env:SPRING_DATASOURCE_PASSWORD = "<your-supabase-db-password>"
```

Or pass it as a JVM property when running Gradle:
```powershell
.\gradlew.bat :taef-server:bootRun -Dspring.datasource.password="<your-supabase-db-password>"
```

---

## 2 — Run Migrations

### Option A: Supabase CLI
```bash
npx supabase db push
```

### Option B: Automatic via Spring Boot Flyway
Migrations run automatically when `taef-server` boots. To run Flyway manually:
```powershell
.\gradlew.bat :taef-server:flywayMigrate -Dflyway.password="<your-supabase-db-password>"
```

> **Note:** On Windows, replace `./gradlew` with `gradlew.bat`.

Migration file: `taef-server/src/main/resources/db/migration/V1__init.sql`

---

## 3 — Run the Tests

```bash
# Run all tests across all modules
./gradlew test

# Run only taef-core tests (includes StateTransitionValidator tests)
./gradlew :taef-core:test

# View the HTML report (Linux/macOS)
open taef-core/build/reports/tests/test/index.html
```

---

## 4 — Start the Applications

### taef-server (port 8080)

Requires the database to be running and migrated first.

```bash
./gradlew :taef-server:bootRun
```

Health check:

```bash
curl http://localhost:8080/health
# {"status":"ok"}
```

### taef-simulator (ports 8081 / 8082 / 8083)

```bash
./gradlew :taef-simulator:bootRun
```

Example interactions:

```bash
# Payment service (port 8081)
curl http://localhost:8081/payment/txn-001/status
curl -X PUT "http://localhost:8081/payment/txn-001/status?value=SUCCESS"

# Order service (port 8082)
curl http://localhost:8082/order/order-001/status
curl -X PUT "http://localhost:8082/order/order-001/status?value=FAILED"

# Inventory service (port 8083)
curl http://localhost:8083/inventory/item-001/status
curl -X PUT "http://localhost:8083/inventory/item-001/status?value=TIMEOUT"
```

---

## Project Structure

```
taef/
├── build.gradle.kts          # Root build — shared Java 21 toolchain and test config
├── settings.gradle.kts       # Module declarations
├── supabase/                 # Supabase configuration & migrations
├── gradlew / gradlew.bat     # Gradle wrapper
├── taef-core/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/java/com/taef/core/
│       │   ├── model/        # TransactionState, ReportedState, RecoveryAction, Evidence, FusionResult
│       │   ├── spi/          # EvidenceSource
│       │   └── engine/       # Coordinator, Collector, FusionEngine, ResourceManager, StateTransitionValidator
│       └── test/java/com/taef/core/engine/
│           └── StateTransitionValidatorTest.java
├── taef-server/
│   ├── build.gradle.kts
│   └── src/main/
│       ├── java/com/taef/server/
│       │   ├── TaefServerApplication.java
│       │   └── controller/HealthController.java
│       └── resources/
│           ├── application.yml
│           └── db/migration/V1__init.sql
└── taef-simulator/
    ├── build.gradle.kts
    └── src/main/
        ├── java/com/taef/simulator/
        │   ├── TaefSimulatorApplication.java
        │   ├── config/MultiPortConfig.java   # Adds Tomcat connectors on 8082 and 8083
        │   └── controller/
        │       ├── PaymentServiceSim.java
        │       ├── OrderServiceSim.java
        │       └── InventoryServiceSim.java
        └── resources/application.yml
```
