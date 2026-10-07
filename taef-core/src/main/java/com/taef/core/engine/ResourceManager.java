package com.taef.core.engine;

import java.time.Duration;

/**
 * Manages resource reservations and their lifecycle transitions for distributed transactions.
 */
public interface ResourceManager {

    /**
     * Reserves a resource for a transaction with the default lease duration.
     *
     * @param resourceId unique resource identifier
     * @param transactionId transaction identifier
     */
    void reserve(String resourceId, String transactionId);

    /**
     * Reserves a resource for a transaction with a specified lease TTL.
     *
     * @param resourceId unique resource identifier
     * @param transactionId transaction identifier
     * @param ttl lease duration
     */
    default void reserve(String resourceId, String transactionId, Duration ttl) {
        reserve(resourceId, transactionId);
    }

    /**
     * Attempts to extend the active lease of an existing reservation.
     *
     * @param resourceId unique resource identifier
     * @param transactionId transaction identifier
     * @param additionalTtl additional lease duration to add from now
     * @return true if the lease was successfully extended, false if expired, released, or not found
     */
    default boolean renewLease(String resourceId, String transactionId, Duration additionalTtl) {
        return false;
    }

    /**
     * Scans and reclaims all expired reservations, transitioning them to EXPIRED and returning
     * their underlying resources to AVAILABLE.
     *
     * @return the number of reclaimed reservations
     */
    default int reclaimExpired() {
        return 0;
    }

    /**
     * Commits a reserved resource for the specified transaction.
     *
     * @param resourceId unique resource identifier
     * @param transactionId transaction identifier
     */
    void commit(String resourceId, String transactionId);

    /**
     * Releases a reserved resource for the specified transaction.
     *
     * @param resourceId unique resource identifier
     * @param transactionId transaction identifier
     */
    void release(String resourceId, String transactionId);
}

