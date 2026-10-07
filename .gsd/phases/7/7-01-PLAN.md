---
phase: 7
plan: 1
wave: 1
depends_on: []
files_modified:
  - taef-core/src/main/java/com/taef/core/model/ReservationStatus.java
  - taef-core/src/main/java/com/taef/core/engine/ResourceManager.java
  - taef-core/src/test/java/com/taef/core/engine/StandardResourceReconcilerTest.java
autonomous: true
user_setup: []
must_haves:
  truths:
    - "ReservationStatus includes EXPIRED enum constant"
    - "ResourceManager defines reserve with Duration, renewLease, and reclaimExpired"
    - "ResourceManager retains backward-compatible default reserve(resourceId, transactionId)"
  artifacts:
    - "taef-core/src/main/java/com/taef/core/model/ReservationStatus.java"
    - "taef-core/src/main/java/com/taef/core/engine/ResourceManager.java"
---

# Plan 7.1: Core Lease Abstractions & Status Extension

<objective>
Extend the framework-independent `taef-core` domain models and `ResourceManager` interface to support reservation lease TTL, lease renewals, active expiration reclamation, and the `EXPIRED` status, preserving 100% backward compatibility for all existing callers.

Purpose: Provide the formal API contracts for lease lifecycle management before server-side database and service implementation.
Output: Extended `ReservationStatus` enum, extended `ResourceManager` interface with default methods, updated core test mocks.
</objective>

<context>
Load for context:
- .gsd/SPEC.md
- .gsd/DECISIONS.md
- taef-core/src/main/java/com/taef/core/model/ReservationStatus.java
- taef-core/src/main/java/com/taef/core/engine/ResourceManager.java
- taef-core/src/test/java/com/taef/core/engine/StandardResourceReconcilerTest.java
</context>

<tasks>

<task type="auto">
  <name>Extend ReservationStatus with EXPIRED</name>
  <files>taef-core/src/main/java/com/taef/core/model/ReservationStatus.java</files>
  <action>
    Add `EXPIRED` enum value to `ReservationStatus.java` alongside `RESERVED`, `COMMITTED`, `RELEASED`.
    Document transition semantics:
    - RESERVED -> COMMITTED (on successful transaction recovery)
    - RESERVED -> RELEASED (on intentional compensation / release)
    - RESERVED -> EXPIRED (when lease TTL expires and is reclaimed)
    AVOID removing or reordering existing enum values because string ordinal or name mappings in repositories/tests depend on them.
  </action>
  <verify>.\gradlew.bat :taef-core:compileJava</verify>
  <done>ReservationStatus contains RESERVED, COMMITTED, RELEASED, EXPIRED.</done>
</task>

<task type="auto">
  <name>Extend ResourceManager interface with TTL and renewal contracts</name>
  <files>
    taef-core/src/main/java/com/taef/core/engine/ResourceManager.java
    taef-core/src/test/java/com/taef/core/engine/StandardResourceReconcilerTest.java
  </files>
  <action>
    In `ResourceManager.java`:
    1. Import `java.time.Duration`.
    2. Retain existing `void reserve(String resourceId, String transactionId);` as a default method delegating to `reserve(resourceId, transactionId, Duration.ofSeconds(60));` or retaining contract.
    3. Add `void reserve(String resourceId, String transactionId, Duration ttl);`.
    4. Add `boolean renewLease(String resourceId, String transactionId, Duration additionalTtl);` which returns true if lease was successfully extended, false if not found or already expired/terminal.
    5. Add `int reclaimExpired();` which reclaims all expired leases and returns the count of reclaimed reservations.
    In `StandardResourceReconcilerTest.java`:
    Update `MockResourceManager` stub to implement the new methods (noop / default implementations).
    AVOID adding Spring or external framework imports to `taef-core`.
  </action>
  <verify>.\gradlew.bat :taef-core:test</verify>
  <done>All 88 taef-core tests compile and pass.</done>
</task>

</tasks>

<verification>
After all tasks, verify:
- [ ] `ReservationStatus.EXPIRED` is accessible
- [ ] `ResourceManager` declares `reserve(..., ttl)`, `renewLease(...)`, and `reclaimExpired()`
- [ ] Core test suite passes with zero failures (`.\gradlew.bat :taef-core:test`)
</verification>

<success_criteria>
- [ ] All tasks verified
- [ ] taef-core compiles cleanly and all 88 unit tests pass
</success_criteria>
