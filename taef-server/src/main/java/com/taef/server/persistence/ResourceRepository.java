package com.taef.server.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ResourceRepository extends JpaRepository<ResourceEntity, String> {

    /**
     * Concurrency-safe insert that does nothing if the resource row already exists.
     * Uses PostgreSQL native ON CONFLICT DO NOTHING to avoid aborting the transaction block.
     *
     * @return the number of rows inserted (1 = inserted, 0 = already existed)
     */
    @Modifying
    @Query(value = "INSERT INTO resources (resource_id, resource_type, status) " +
            "VALUES (:resourceId, 'GENERIC', 'AVAILABLE') " +
            "ON CONFLICT (resource_id) DO NOTHING",
            nativeQuery = true)
    int insertIfAbsent(@Param("resourceId") String resourceId);

    /**
     * Atomically transitions a resource from AVAILABLE to RESERVED.
     * Under PostgreSQL READ_COMMITTED, this UPDATE acquires a row-level lock,
     * ensuring that exactly one concurrent caller succeeds when two race for the same resource.
     *
     * @return the number of rows updated (1 = success, 0 = resource not AVAILABLE or not found)
     */
    @Modifying
    @Query(value = "UPDATE resources SET status = 'RESERVED' WHERE resource_id = :resourceId AND status = 'AVAILABLE'",
            nativeQuery = true)
    int lockAndReserve(@Param("resourceId") String resourceId);

    /**
     * Unconditionally sets the resource status. Used after commit/release of a reservation
     * to return the resource to AVAILABLE.
     *
     * @return the number of rows updated
     */
    @Modifying
    @Query(value = "UPDATE resources SET status = :status WHERE resource_id = :resourceId",
            nativeQuery = true)
    int updateStatus(@Param("resourceId") String resourceId, @Param("status") String status);

    /**
     * Resets status to AVAILABLE for a list of resource IDs whose reservations have expired.
     *
     * @param resourceIds list of resource IDs to reset
     * @return count of updated rows
     */
    @Modifying
    @Query(value = "UPDATE resources SET status = 'AVAILABLE' WHERE resource_id IN (:resourceIds) AND status = 'RESERVED'",
            nativeQuery = true)
    int resetResourcesToAvailable(@Param("resourceIds") java.util.List<String> resourceIds);
}
