# Plan 11.2: Participant Simulators Operational Extensions & Fault Injection — Summary

## Execution Overview
Plan 11.2 extended the participant simulator microservices in `taef-simulator` (`PaymentServiceSim`, `InventoryServiceSim`, `OrderServiceSim`) with realistic transactional business endpoints (`POST /payment/charge`, `POST /inventory/reserve`, `POST /inventory/release`, `POST /order/create`), fault injection toggles (`TIMEOUT_AFTER_COMMIT`, `DECLINED`, `OUT_OF_STOCK`, `TIMEOUT`), idempotency guards, and 25 comprehensive unit tests, while preserving 100% backward compatibility for all existing `GET/PUT /{service}/{id}/status` endpoints.

## Key Deliverables & Changes
1. **Payment Simulator (`taef-simulator/src/main/java/com/taef/simulator/`)**:
   - Models: `PaymentChargeRequest`, `PaymentChargeResponse`, `PaymentRecord`.
   - `PaymentServiceSim`:
     - Internal `paymentStore` tracking `PaymentRecord(status, paymentId)`.
     - First-check idempotency guard: returns cached outcome upon repeated charge requests with the same `transactionId`.
     - `TIMEOUT_AFTER_COMMIT` ordering invariant: records `SUCCESS` in `paymentStore` *prior* to returning HTTP 504, guaranteeing that TAEF's `PaymentEvidenceSource` queries discover the committed outcome during recovery.
     - `DECLINED` fault mode: records `FAILED` and returns HTTP 400.
     - Default normal charge: generates `paymentId`, records `SUCCESS`, and returns HTTP 200.
     - Preserves legacy `GET /payment/{id}/status` and `PUT /payment/{id}/status`.

2. **Inventory Simulator (`taef-simulator/src/main/java/com/taef/simulator/`)**:
   - Models: `InventoryItem`, `InventoryReserveRequest`, `InventoryReleaseRequest`.
   - `InventoryServiceSim`:
     - In-memory `stockStore` tracking product stocks (`PROD-KEYBOARD: 10`, `PROD-MOUSE: 10`, `PROD-HEADPHONES: 10`, `PROD-MONITOR: 5`).
     - Thread-safe synchronized reservation logic: atomically checks all items and deducts stock, returning 409 CONFLICT on insufficient stock.
     - Fault modes: `OUT_OF_STOCK` (forces 409 and `FAILED` status) and `TIMEOUT` (records `SUCCESS` and returns 504).
     - `POST /inventory/release`: restores stock and sets status to `"RELEASED"`.
     - `POST /inventory/reset`: restores initial stock and clears status store.
     - `GET /inventory/stock`: returns current stock snapshot.
     - Preserves legacy `GET /inventory/{id}/status` and `PUT /inventory/{id}/status`.

3. **Order Simulator (`taef-simulator/src/main/java/com/taef/simulator/`)**:
   - Models: `OrderCreateRequest`.
   - `OrderServiceSim`:
     - `POST /order/create`: supports `TIMEOUT` (records `SUCCESS`, returns 504) and `FAILED` (records `FAILED`, returns 400).
     - Preserves legacy `GET /order/{id}/status` and `PUT /order/{id}/status`.

4. **Build Configuration (`taef-simulator/build.gradle`)**:
   - Added `testRuntimeOnly 'org.junit.platform:junit-platform-launcher'` required by Gradle 9+.

5. **Unit Tests (`taef-simulator/src/test/java/com/taef/simulator/controller/`)**:
   - `PaymentServiceSimTest` (9 tests): Normal charge, declined charge, timeout-after-commit commit persistence, duplicate charge idempotency (success and declined), legacy status round-trip, invalid value rejection, and independence between legacy and POST operations.
   - `InventoryServiceSimTest` (10 tests): Normal reserve, natural out of stock, forced OUT_OF_STOCK fault, TIMEOUT fault, release and stock restoration, concurrent reservation contention (exactly 1 succeeds on 1-unit stock with zero over-allocation), reset, legacy round-trip, and invalid status rejection.
   - `OrderServiceSimTest` (6 tests): Normal create, TIMEOUT fault, FAILED fault, legacy round-trip, unset status UNKNOWN, and invalid status rejection.

## Verification
- `.\gradlew.bat :taef-simulator:compileJava` — SUCCESS
- `.\gradlew.bat :taef-simulator:test` — 25/25 tests passed cleanly (0 failures, 0 skipped).

## Commits
- `69f57c0 feat(phase-11): extend PaymentServiceSim with idempotent charge endpoint and fault injection`
- `dcc0b43 feat(phase-11): extend InventoryServiceSim with reserve and release operations`
- `898f6e8 feat(phase-11): extend OrderServiceSim and implement comprehensive simulator unit tests`
