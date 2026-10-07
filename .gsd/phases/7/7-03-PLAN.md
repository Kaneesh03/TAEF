---
phase: 7
plan: 3
wave: 3
depends_on:
  - "7-01"
  - "7-02"
files_modified:
  - taef-server/src/main/java/com/taef/server/resource/ResourceManagerImpl.java
  - taef-server/src/test/java/com/taef/server/resource/ResourceManagerImplIT.java
autonomous: true
user_setup: []
must_haves:
  truths:
    - "ResourceManagerImpl sets expires_at = now + ttl on reservation creation"
    - "ResourceManagerImpl opportunistically reclaims expired reservations during reserve()"
    - "reclaimExpired() bulk-expires reservations past TTL and returns count"
    - "renewLease() successfully extends active leases and rejects already-expired or terminal reservations"
    - "All integration tests pass including concurrency tests and existing Phase 1-6.1 baseline"
  artifacts:
    - "taef-server/src/main/java/com/taef/server/resource/ResourceManagerImpl.java"
    - "taef-server/src/test/java/com/taef/server/resource/ResourceManagerImplIT.java"
---

# Plan 7.3: Lease Lifecycle Implementation & Comprehensive Integration Tests

<objective>
Implement the full reservation lease lifecycle in `ResourceManagerImpl`, wire default TTL configuration, implement opportunistic takeover in `reserve()`, active bulk reclamation in `reclaimExpired()`, atomic `renewLease()`, and validate with multi-threaded concurrency and lifecycle integration tests.

Purpose: Complete the functional and operational guarantees for Phase 7 lease management, ensuring that abandoned transactions do not lock resources indefinitely.
Output: Hardened `ResourceManagerImpl` with lease support and comprehensive test coverage in `ResourceManagerImplIT`.
</objective>

<context>
Load for context:
- .gsd/SPEC.md
- .gsd/DECISIONS.md
- .gsd/phases/7/7-01-PLAN.md
- .gsd/phases/7/7-02-PLAN.md
- taef-server/src/main/java/com/taef/server/resource/ResourceManagerImpl.java
- taef-server/src/test/java/com/taef/server/resource/ResourceManagerImplIT.java
</context>

<tasks>

<task type="auto">
  <name>Implement lease computation, opportunistic takeover, renewal, and reclamation in ResourceManagerImpl</name>
  <files>taef-server/src/main/java/com/taef/server/resource/ResourceManagerImpl.java</files>
  <action>
    In `ResourceManagerImpl.java`:
    1. Inject `@Value("${taef.resource.default-lease-ttl:60s}") Duration defaultLeaseTtl`.
    2. In `reserve(String resourceId, String transactionId)`:
       Delegate to `reserve(resourceId, transactionId, defaultLeaseTtl)`.
    3. In `reserve(String resourceId, String transactionId, Duration ttl)`:
       a. Validate arguments (not null, ttl > 0).
       b. Check idempotency: if current transaction already has a RESERVED reservation for `resourceId`, return early.
       c. Concurrency-safe resource upsert: `resourceRepository.insertIfAbsent(resourceId);`.
       d. Attempt atomic conditional reservation: `int updatedRows = resourceRepository.lockAndReserve(resourceId);`.
       e. Opportunistic takeover: If `updatedRows == 0`, check if the existing reservation is expired:
          - Call `resourceReservationRepository.expireSpecificReservation(resourceId, Instant.now());`.
          - If a row was expired, retry `resourceRepository.lockAndReserve(resourceId)`.
          - If still 0, throw `IllegalStateException("Resource " + resourceId + " is not available for reservation")`.
       f. Create `ResourceReservationEntity` with `status = RESERVED`, `reservedAt = now`, and `expiresAt = now.plus(ttl)`.
    4. In `renewLease(String resourceId, String transactionId, Duration additionalTtl)`:
       a. Validate arguments.
       b. Compute `newExpiresAt = Instant.now().plus(additionalTtl)`.
       c. Execute atomic update: `int rows = resourceReservationRepository.extendActiveLease(resourceId, txUuid, newExpiresAt, Instant.now());`.
       d. Return `rows > 0` (true if lease was extended, false if expired, released, or not found).
    5. In `reclaimExpired()`:
       a. `Instant now = Instant.now();`.
       b. Find expired resource IDs: `List<String> expiredIds = resourceReservationRepository.findExpiredResourceIds(now);`.
       c. If empty, return 0.
       d. Bulk update reservation statuses: `int reclaimed = resourceReservationRepository.bulkExpireReservations(now);`.
       e. Reset resource statuses: `resourceRepository.resetResourcesToAvailable(expiredIds);`.
       f. Return `reclaimed`.
    AVOID relaxing Phase 6.1 exclusivity or TOCTOU protections.
  </action>
  <verify>.\gradlew.bat :taef-server:compileJava</verify>
  <done>ResourceManagerImpl implements the complete lease lifecycle.</done>
</task>

<task type="auto">
  <name>Add lease expiration, takeover, renewal, and bulk reclamation tests to ResourceManagerImplIT</name>
  <files>taef-server/src/test/java/com/taef/server/resource/ResourceManagerImplIT.java</files>
  <action>
    In `ResourceManagerImplIT.java`, add comprehensive tests:
    1. Test lease expiration & opportunistic takeover:
       - Tx1 reserves R with short TTL (e.g., 50ms) or manually backdated `expires_at`.
       - Wait or ensure timestamp is in the past.
       - Tx2 calls `reserve(R, tx2)`.
       - Verify Tx2 succeeds! Old reservation is `EXPIRED`, new reservation is `RESERVED`, resource is held by Tx2.
    2. Test active bulk reclamation via `reclaimExpired()`:
       - Seed 2 expired reservations and 1 active unexpired reservation.
       - Call `resourceManager.reclaimExpired()`.
       - Verify returned count is 2. Both expired reservations are `EXPIRED`, and their resources are `AVAILABLE`. The unexpired one remains `RESERVED`.
    3. Test lease renewal on active reservation:
       - Tx1 reserves R with TTL.
       - Call `renewLease(R, tx1, Duration.ofMinutes(5))`.
       - Verify returns true and `expires_at` is extended.
    4. Test lease renewal rejection after expiration:
       - Tx1 reservation expires.
       - Tx1 attempts `renewLease(R, tx1, Duration.ofMinutes(5))`.
       - Verify returns false (cannot revive expired lease).
    5. Verify existing tests (A through E) continue to pass.
  </action>
  <verify>.\gradlew.bat clean test</verify>
  <done>Full clean test suite passes with all new lease tests and 146+ historical tests.</done>
</task>

</tasks>

<verification>
After all tasks, verify:
- [ ] `ResourceManagerImpl` sets `expires_at` on creation
- [ ] Opportunistic takeover reclaims expired resource during `reserve()`
- [ ] `reclaimExpired()` bulk-reclaims expired reservations and frees resources
- [ ] `renewLease()` extends valid active leases and rejects expired/terminal ones
- [ ] `.\gradlew.bat clean test` passes with zero failures across all modules
</verification>

<success_criteria>
- [ ] All tasks verified
- [ ] Total test count increases with new Phase 7 tests
- [ ] Zero regressions against the 146 historical test baseline
</success_criteria>
