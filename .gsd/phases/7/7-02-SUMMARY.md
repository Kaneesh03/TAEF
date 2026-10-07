# Plan 7.2: Database Repositories & Atomic Lease Queries — Summary

## Execution Overview
- **Phase**: 7 (Reservation Lease TTL & Expiration Management)
- **Plan**: 7.2 (Wave 2)
- **Status**: Complete ✓
- **Commits**:
  - `aa7616b`: `feat(phase-7): add atomic expiration and renewal queries to ResourceReservationRepository`
  - `256d6c7`: `feat(phase-7): add resetResourcesToAvailable query and configure default lease TTL`

## Implemented Deliverables
1. **`ResourceReservationRepository` Atomic Queries**:
   - `findByResourceIdAndStatus`: Lookup active reservation for a resource.
   - `bulkExpireReservations(Instant now)`: Bulk transitions expired `RESERVED` reservations to `EXPIRED`.
   - `findExpiredResourceIds(Instant now)`: Retrieves resource IDs of all expired reservations.
   - `extendActiveLease(resourceId, txId, newExpiresAt, now)`: Atomic conditional UPDATE extending `expires_at` only if still `RESERVED` and not yet expired.
   - `expireSpecificReservation(resourceId, now)`: Atomic conditional UPDATE expiring a specific resource's reservation for opportunistic takeover.
2. **`ResourceRepository` Updates & Configuration**:
   - `resetResourcesToAvailable(List<String> resourceIds)`: Resets resources with expired reservations back to `AVAILABLE`.
   - `application.yml`: Added `taef.resource.default-lease-ttl: 60s`.

## Verification Results
- `.\gradlew.bat :taef-server:compileJava`: BUILD SUCCESSFUL.
