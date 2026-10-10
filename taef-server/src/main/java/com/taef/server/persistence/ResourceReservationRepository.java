package com.taef.server.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ResourceReservationRepository extends JpaRepository<ResourceReservationEntity, Long> {

    List<ResourceReservationEntity> findByTransactionId(UUID transactionId);

    List<ResourceReservationEntity> findByTransactionIdOrderByReservedAtAsc(UUID transactionId);

    Optional<ResourceReservationEntity> findByResourceIdAndTransactionId(String resourceId, UUID transactionId);

    List<ResourceReservationEntity> findByTransactionIdAndStatus(UUID transactionId, String status);

    Optional<ResourceReservationEntity> findByResourceIdAndStatus(String resourceId, String status);

    /**
     * Bulk updates all reservations whose lease has expired to EXPIRED.
     *
     * @param now current timestamp threshold
     * @return count of updated reservation rows
     */
    @Modifying
    @Query(value = "UPDATE resource_reservations SET status = 'EXPIRED' WHERE status = 'RESERVED' AND expires_at < :now",
            nativeQuery = true)
    int bulkExpireReservations(@Param("now") Instant now);

    /**
     * Finds resource IDs of all reservations currently RESERVED and past their expiration timestamp.
     *
     * @param now current timestamp threshold
     * @return list of expired resource IDs
     */
    @Query(value = "SELECT resource_id FROM resource_reservations WHERE status = 'RESERVED' AND expires_at < :now",
            nativeQuery = true)
    List<String> findExpiredResourceIds(@Param("now") Instant now);

    /**
     * Atomically extends the lease expiration timestamp if the reservation is still RESERVED
     * and has not yet expired.
     *
     * @param resourceId resource identifier
     * @param txId transaction identifier
     * @param newExpiresAt new expiration timestamp
     * @param now current timestamp
     * @return 1 if successfully extended, 0 if expired, terminal, or absent
     */
    @Modifying
    @Query(value = "UPDATE resource_reservations SET expires_at = :newExpiresAt " +
            "WHERE resource_id = :resourceId AND transaction_id = :txId AND status = 'RESERVED' AND expires_at > :now",
            nativeQuery = true)
    int extendActiveLease(@Param("resourceId") String resourceId,
                          @Param("txId") UUID txId,
                          @Param("newExpiresAt") Instant newExpiresAt,
                          @Param("now") Instant now);

    /**
     * Atomically marks a specific resource's reservation as EXPIRED if it is past its TTL.
     * Used for opportunistic takeover during reserve().
     *
     * @param resourceId resource identifier
     * @param now current timestamp
     * @return 1 if expired, 0 if not expired or not found
     */
    @Modifying
    @Query(value = "UPDATE resource_reservations SET status = 'EXPIRED' " +
            "WHERE resource_id = :resourceId AND status = 'RESERVED' AND expires_at < :now",
            nativeQuery = true)
    int expireSpecificReservation(@Param("resourceId") String resourceId, @Param("now") Instant now);

    long countByStatus(String status);

    @Query("SELECT COUNT(r) FROM ResourceReservationEntity r WHERE r.status = 'RESERVED' AND (r.expiresAt IS NULL OR r.expiresAt >= :now)")
    long countActiveReserved(@Param("now") Instant now);

    @Query("SELECT COUNT(r) FROM ResourceReservationEntity r WHERE r.status = 'RESERVED' AND r.expiresAt < :now")
    long countExpiredReserved(@Param("now") Instant now);
}

