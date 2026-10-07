package com.taef.server.resource;

import com.taef.core.engine.ResourceManager;
import com.taef.core.model.ReservationStatus;
import com.taef.server.persistence.ResourceEntity;
import com.taef.server.persistence.ResourceRepository;
import com.taef.server.persistence.ResourceReservationEntity;
import com.taef.server.persistence.ResourceReservationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA implementation of {@link ResourceManager} managing local database resource reservations.
 *
 * <p><b>Concurrency Safety (Phase 6.1):</b> Reservation acquisition uses an atomic conditional
 * {@code UPDATE resources SET status = 'RESERVED' WHERE resource_id = ? AND status = 'AVAILABLE'}
 * which acquires a PostgreSQL row-level lock under {@code READ_COMMITTED} isolation.
 * This guarantees that at most one transaction can hold a reservation for a given resource.
 *
 * <p><b>Idempotency:</b> If the same transaction calls {@code reserve()} twice for the same resource,
 * the existing reservation is detected via {@code findByResourceIdAndTransactionId} and no duplicate
 * row is created. {@code commit()} and {@code release()} guard against re-processing already-terminal
 * reservations.
 */
@Service
public class ResourceManagerImpl implements ResourceManager {

    private final ResourceRepository resourceRepository;
    private final ResourceReservationRepository resourceReservationRepository;
    private final Duration defaultLeaseTtl;

    @Autowired
    public ResourceManagerImpl(ResourceRepository resourceRepository,
                               ResourceReservationRepository resourceReservationRepository,
                               @Value("${taef.resource.default-lease-ttl:60s}") Duration defaultLeaseTtl) {
        this.resourceRepository = resourceRepository;
        this.resourceReservationRepository = resourceReservationRepository;
        this.defaultLeaseTtl = defaultLeaseTtl != null ? defaultLeaseTtl : Duration.ofSeconds(60);
    }

    public ResourceManagerImpl(ResourceRepository resourceRepository,
                               ResourceReservationRepository resourceReservationRepository) {
        this(resourceRepository, resourceReservationRepository, Duration.ofSeconds(60));
    }

    @Override
    @Transactional
    public void reserve(String resourceId, String transactionId) {
        reserve(resourceId, transactionId, defaultLeaseTtl);
    }

    @Override
    @Transactional
    public void reserve(String resourceId, String transactionId, java.time.Duration ttl) {
        Objects.requireNonNull(resourceId, "resourceId must not be null");
        Objects.requireNonNull(transactionId, "transactionId must not be null");
        Objects.requireNonNull(ttl, "ttl must not be null");
        if (ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        UUID txUuid = UUID.fromString(transactionId);

        // 1. Idempotency: if this transaction already has a reservation for this resource, return early
        Optional<ResourceReservationEntity> existing =
                resourceReservationRepository.findByResourceIdAndTransactionId(resourceId, txUuid);
        if (existing.isPresent()) {
            return;
        }

        // 2. Ensure resource row exists (concurrency-safe PostgreSQL upsert without aborting transaction block)
        resourceRepository.insertIfAbsent(resourceId);

        // 3. Atomic conditional UPDATE: AVAILABLE -> RESERVED
        //    Under PostgreSQL READ_COMMITTED, UPDATE acquires a row-level lock.
        //    If two transactions race, one sees status='AVAILABLE' and updates it;
        //    the other sees status='RESERVED' and the WHERE clause matches 0 rows.
        int updatedRows = resourceRepository.lockAndReserve(resourceId);

        if (updatedRows == 0) {
            // Opportunistic takeover: Check if the existing reservation is expired
            Instant now = Instant.now();
            int expiredCount = resourceReservationRepository.expireSpecificReservation(resourceId, now);
            if (expiredCount > 0) {
                // Expired reservation row was transitioned to EXPIRED.
                // Reset resource row to AVAILABLE and retry lockAndReserve.
                resourceRepository.resetResourcesToAvailable(java.util.List.of(resourceId));
                updatedRows = resourceRepository.lockAndReserve(resourceId);
            }
        }

        if (updatedRows == 0) {
            // Resource is not AVAILABLE and not expired — another active transaction owns it
            throw new IllegalStateException(
                    "Resource " + resourceId + " is not available for reservation"
            );
        }

        // 4. Create the reservation row linking this resource to this transaction
        Instant now = Instant.now();
        ResourceReservationEntity reservation = new ResourceReservationEntity(
                resourceId,
                txUuid,
                ReservationStatus.RESERVED.name(),
                now,
                now.plus(ttl)
        );
        resourceReservationRepository.save(reservation);
    }

    @Override
    @Transactional
    public boolean renewLease(String resourceId, String transactionId, java.time.Duration additionalTtl) {
        Objects.requireNonNull(resourceId, "resourceId must not be null");
        Objects.requireNonNull(transactionId, "transactionId must not be null");
        Objects.requireNonNull(additionalTtl, "additionalTtl must not be null");
        if (additionalTtl.isNegative() || additionalTtl.isZero()) {
            throw new IllegalArgumentException("additionalTtl must be positive");
        }

        UUID txUuid = UUID.fromString(transactionId);
        Instant now = Instant.now();
        Instant newExpiresAt = now.plus(additionalTtl);

        int rows = resourceReservationRepository.extendActiveLease(resourceId, txUuid, newExpiresAt, now);
        return rows > 0;
    }

    @Override
    @Transactional
    public int reclaimExpired() {
        Instant now = Instant.now();
        java.util.List<String> expiredIds = resourceReservationRepository.findExpiredResourceIds(now);
        if (expiredIds.isEmpty()) {
            return 0;
        }

        int reclaimed = resourceReservationRepository.bulkExpireReservations(now);
        resourceRepository.resetResourcesToAvailable(expiredIds);
        return reclaimed;
    }

    @Override
    @Transactional
    public void commit(String resourceId, String transactionId) {
        Objects.requireNonNull(resourceId, "resourceId must not be null");
        Objects.requireNonNull(transactionId, "transactionId must not be null");

        UUID txUuid = UUID.fromString(transactionId);

        ResourceReservationEntity reservation = resourceReservationRepository
                .findByResourceIdAndTransactionId(resourceId, txUuid)
                .orElseThrow(() -> new IllegalStateException(
                        "Reservation not found for resource " + resourceId + " in transaction " + transactionId
                ));

        // Idempotency guard: skip if already committed
        if (ReservationStatus.COMMITTED.name().equals(reservation.getStatus())) {
            return;
        }

        reservation.setStatus(ReservationStatus.COMMITTED.name());
        resourceReservationRepository.save(reservation);

        resourceRepository.updateStatus(resourceId, "AVAILABLE");
    }

    @Override
    @Transactional
    public void release(String resourceId, String transactionId) {
        Objects.requireNonNull(resourceId, "resourceId must not be null");
        Objects.requireNonNull(transactionId, "transactionId must not be null");

        UUID txUuid = UUID.fromString(transactionId);

        ResourceReservationEntity reservation = resourceReservationRepository
                .findByResourceIdAndTransactionId(resourceId, txUuid)
                .orElseThrow(() -> new IllegalStateException(
                        "Reservation not found for resource " + resourceId + " in transaction " + transactionId
                ));

        // Idempotency guard: skip if already released
        if (ReservationStatus.RELEASED.name().equals(reservation.getStatus())) {
            return;
        }

        reservation.setStatus(ReservationStatus.RELEASED.name());
        resourceReservationRepository.save(reservation);

        resourceRepository.updateStatus(resourceId, "AVAILABLE");
    }
}

