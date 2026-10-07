---
phase: 7
plan: 2
wave: 2
depends_on:
  - "7-01"
files_modified:
  - taef-server/src/main/java/com/taef/server/persistence/ResourceReservationRepository.java
  - taef-server/src/main/java/com/taef/server/persistence/ResourceRepository.java
  - taef-server/src/main/resources/application.yml
autonomous: true
user_setup: []
must_haves:
  truths:
    - "ResourceReservationRepository provides atomic native SQL queries to find expired reservations and transition them to EXPIRED"
    - "ResourceReservationRepository provides atomic renew query checking status = 'RESERVED' and expires_at > now()"
    - "ResourceRepository provides query to return resources associated with expired reservations back to AVAILABLE"
    - "taef-server configuration includes default lease TTL"
  artifacts:
    - "taef-server/src/main/java/com/taef/server/persistence/ResourceReservationRepository.java"
    - "taef-server/src/main/java/com/taef/server/persistence/ResourceRepository.java"
---

# Plan 7.2: Database Repositories & Atomic Lease Queries

<objective>
Equip `ResourceReservationRepository` and `ResourceRepository` with atomic, PostgreSQL-native query methods to query expired reservations, bulk-transition them to `EXPIRED`, atomically renew active leases, and reset expired resources to `AVAILABLE`, all under `READ_COMMITTED` transaction isolation.

Purpose: Provide atomic database primitives to prevent race conditions during expiration reclamation, opportunistic takeover, and lease renewals.
Output: Query methods in JPA repositories, configuration properties for lease TTL.
</objective>

<context>
Load for context:
- .gsd/SPEC.md
- .gsd/DECISIONS.md
- .gsd/phases/7/7-01-PLAN.md
- taef-server/src/main/java/com/taef/server/persistence/ResourceReservationRepository.java
- taef-server/src/main/java/com/taef/server/persistence/ResourceRepository.java
- taef-server/src/main/resources/application.yml
</context>

<tasks>

<task type="auto">
  <name>Add atomic expiration and renewal queries to ResourceReservationRepository</name>
  <files>taef-server/src/main/java/com/taef/server/persistence/ResourceReservationRepository.java</files>
  <action>
    In `ResourceReservationRepository.java`:
    1. Add query to find active reservation by resourceId:
       `Optional<ResourceReservationEntity> findByResourceIdAndStatus(String resourceId, String status);`
    2. Add native modifying query for bulk expiring reservations past their TTL:
       `@Modifying @Query(value = "UPDATE resource_reservations SET status = 'EXPIRED' WHERE status = 'RESERVED' AND expires_at < :now", nativeQuery = true) int bulkExpireReservations(@Param("now") Instant now);`
    3. Add native query to find all resource IDs of reservations currently expired:
       `@Query(value = "SELECT resource_id FROM resource_reservations WHERE status = 'RESERVED' AND expires_at < :now", nativeQuery = true) List<String> findExpiredResourceIds(@Param("now") Instant now);`
    4. Add atomic renew query that only extends if still RESERVED and not yet expired:
       `@Modifying @Query(value = "UPDATE resource_reservations SET expires_at = :newExpiresAt WHERE resource_id = :resourceId AND transaction_id = :txId AND status = 'RESERVED' AND expires_at > :now", nativeQuery = true) int extendActiveLease(@Param("resourceId") String resourceId, @Param("txId") UUID txId, @Param("newExpiresAt") Instant newExpiresAt, @Param("now") Instant now);`
    5. Add atomic query to expire a specific resource's reservation (for opportunistic takeover in reserve):
       `@Modifying @Query(value = "UPDATE resource_reservations SET status = 'EXPIRED' WHERE resource_id = :resourceId AND status = 'RESERVED' AND expires_at < :now", nativeQuery = true) int expireSpecificReservation(@Param("resourceId") String resourceId, @Param("now") Instant now);`
    AVOID non-atomic read-then-write updates. All state mutations must use native conditional UPDATEs to prevent TOCTOU races.
  </action>
  <verify>.\gradlew.bat :taef-server:compileJava</verify>
  <done>ResourceReservationRepository compiles with atomic query methods.</done>
</task>

<task type="auto">
  <name>Add bulk status reset query to ResourceRepository and configure default TTL</name>
  <files>
    taef-server/src/main/java/com/taef/server/persistence/ResourceRepository.java
    taef-server/src/main/resources/application.yml
  </files>
  <action>
    In `ResourceRepository.java`:
    1. Add native query to reset status to 'AVAILABLE' for resources whose reservations have expired:
       `@Modifying @Query(value = "UPDATE resources SET status = 'AVAILABLE' WHERE resource_id IN (:resourceIds) AND status = 'RESERVED'", nativeQuery = true) int resetResourcesToAvailable(@Param("resourceIds") List<String> resourceIds);`
    In `application.yml`:
    Add property:
    ```yaml
    taef:
      resource:
        default-lease-ttl: 60s
    ```
    AVOID changing database schema or `V1__init.sql` (schema already has `expires_at TIMESTAMP`).
  </action>
  <verify>.\gradlew.bat :taef-server:compileJava</verify>
  <done>Repositories compile and application configuration contains lease TTL property.</done>
</task>

</tasks>

<verification>
After all tasks, verify:
- [ ] `ResourceReservationRepository` contains atomic SQL queries for expiration, bulk reclamation, and lease renewal
- [ ] `ResourceRepository` contains reset query for expired resource IDs
- [ ] `application.yml` contains `default-lease-ttl`
- [ ] `taef-server` compiles without errors
</verification>

<success_criteria>
- [ ] All tasks verified
- [ ] Compilation succeeds for all server modules
</success_criteria>
