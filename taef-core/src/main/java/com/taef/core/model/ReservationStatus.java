package com.taef.core.model;

/**
 * Status of a resource reservation during the distributed transaction lifecycle.
 *
 * <p>Lifecycle transitions:
 * <ul>
 *   <li>{@code RESERVED -> COMMITTED}: On successful transaction recovery.</li>
 *   <li>{@code RESERVED -> RELEASED}: On intentional compensation or release.</li>
 *   <li>{@code RESERVED -> EXPIRED}: When lease TTL expires and is reclaimed.</li>
 * </ul>
 */
public enum ReservationStatus {
    RESERVED,
    COMMITTED,
    RELEASED,
    EXPIRED
}
