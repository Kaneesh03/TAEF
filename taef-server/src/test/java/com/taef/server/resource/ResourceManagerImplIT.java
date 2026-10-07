package com.taef.server.resource;

import com.taef.core.engine.ResourceManager;
import com.taef.core.model.ReservationStatus;
import com.taef.server.persistence.ResourceEntity;
import com.taef.server.persistence.ResourceRepository;
import com.taef.server.persistence.ResourceReservationEntity;
import com.taef.server.persistence.ResourceReservationRepository;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import com.taef.core.model.TransactionState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
class ResourceManagerImplIT {

    static {
        System.setProperty("user.timezone", "UTC");
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
    }

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private ResourceManager resourceManager;

    @Autowired
    private ResourceRepository resourceRepository;

    @Autowired
    private ResourceReservationRepository resourceReservationRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @BeforeEach
    void cleanUp() {
        resourceReservationRepository.deleteAll();
        resourceRepository.deleteAll();
        transactionRepository.deleteAll();
    }

    private UUID createDummyTransaction(String orderId) {
        UUID txId = UUID.randomUUID();
        TransactionEntity tx = new TransactionEntity(txId, orderId, TransactionState.CREATED, Instant.now(), Instant.now());
        transactionRepository.save(tx);
        return txId;
    }

    @Test
    @DisplayName("A. Two concurrent transactions attempting to reserve the same resource: exactly one succeeds")
    void testConcurrentReservationsExclusivity() throws Exception {
        String resourceId = "CONCURRENT-RES-1";
        UUID tx1 = createDummyTransaction("ORDER-CONC-1");
        UUID tx2 = createDummyTransaction("ORDER-CONC-2");

        int threadCount = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failCount = new AtomicInteger(0);

        Callable<Void> task1 = () -> {
            readyLatch.countDown();
            startLatch.await();
            try {
                resourceManager.reserve(resourceId, tx1.toString());
                successCount.incrementAndGet();
            } catch (IllegalStateException e) {
                failCount.incrementAndGet();
            }
            return null;
        };

        Callable<Void> task2 = () -> {
            readyLatch.countDown();
            startLatch.await();
            try {
                resourceManager.reserve(resourceId, tx2.toString());
                successCount.incrementAndGet();
            } catch (IllegalStateException e) {
                failCount.incrementAndGet();
            }
            return null;
        };

        Future<Void> f1 = executor.submit(task1);
        Future<Void> f2 = executor.submit(task2);

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown(); // Release both threads simultaneously

        f1.get(10, TimeUnit.SECONDS);
        f2.get(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(successCount.get()).isEqualTo(1);
        assertThat(failCount.get()).isEqualTo(1);

        ResourceEntity resource = resourceRepository.findById(resourceId).orElseThrow();
        assertThat(resource.getStatus()).isEqualTo("RESERVED");

        List<ResourceReservationEntity> reservations = resourceReservationRepository.findAll();
        assertThat(reservations).hasSize(1);
        assertThat(reservations.get(0).getResourceId()).isEqualTo(resourceId);
        assertThat(reservations.get(0).getStatus()).isEqualTo(ReservationStatus.RESERVED.name());
    }

    @Test
    @DisplayName("B. Same transaction calling reserve() twice behaves idempotently without duplicates")
    void testReserveIdempotentForSameTransaction() {
        String resourceId = "IDEMP-RES-1";
        UUID tx = createDummyTransaction("ORDER-IDEMP-1");

        resourceManager.reserve(resourceId, tx.toString());
        // Second call with same transactionId
        resourceManager.reserve(resourceId, tx.toString());

        List<ResourceReservationEntity> reservations = resourceReservationRepository.findByTransactionId(tx);
        assertThat(reservations).hasSize(1);
        assertThat(reservations.get(0).getResourceId()).isEqualTo(resourceId);
        assertThat(reservations.get(0).getStatus()).isEqualTo(ReservationStatus.RESERVED.name());
    }

    @Test
    @DisplayName("C. Pre-existing resource with AVAILABLE status is successfully reserved")
    void testExistingAvailableResourceReserved() {
        String resourceId = "PRE-EXISTING-RES-1";
        resourceRepository.save(new ResourceEntity(resourceId, "GENERIC", "AVAILABLE"));

        UUID tx = createDummyTransaction("ORDER-PRE-1");
        resourceManager.reserve(resourceId, tx.toString());

        ResourceEntity updated = resourceRepository.findById(resourceId).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo("RESERVED");

        Optional<ResourceReservationEntity> res =
                resourceReservationRepository.findByResourceIdAndTransactionId(resourceId, tx);
        assertThat(res).isPresent();
        assertThat(res.get().getStatus()).isEqualTo(ReservationStatus.RESERVED.name());
    }

    @Test
    @DisplayName("D. Existing resource already RESERVED by another transaction fails deterministically")
    void testResourceAlreadyReservedByAnotherTransactionFails() {
        String resourceId = "ALREADY-RESERVED-RES-1";
        UUID tx1 = createDummyTransaction("ORDER-OWNER-1");
        UUID tx2 = createDummyTransaction("ORDER-CALLER-2");

        resourceManager.reserve(resourceId, tx1.toString());

        assertThatThrownBy(() -> resourceManager.reserve(resourceId, tx2.toString()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not available for reservation");

        // Verify tx2 did not acquire any reservation
        List<ResourceReservationEntity> tx2Reservations = resourceReservationRepository.findByTransactionId(tx2);
        assertThat(tx2Reservations).isEmpty();

        // Verify resource remains reserved by tx1
        ResourceEntity resource = resourceRepository.findById(resourceId).orElseThrow();
        assertThat(resource.getStatus()).isEqualTo("RESERVED");
    }

    @Test
    @DisplayName("E. commit() and release() return resource to AVAILABLE and allow subsequent reservation")
    void testCommitAndReleaseFreesResource() {
        String resourceId = "COMMITTED-RES-1";
        UUID tx1 = createDummyTransaction("ORDER-TX1");
        UUID tx2 = createDummyTransaction("ORDER-TX2");

        resourceManager.reserve(resourceId, tx1.toString());
        resourceManager.commit(resourceId, tx1.toString());

        ResourceEntity resAfterCommit = resourceRepository.findById(resourceId).orElseThrow();
        assertThat(resAfterCommit.getStatus()).isEqualTo("AVAILABLE");

        // tx2 can now reserve it
        resourceManager.reserve(resourceId, tx2.toString());
        ResourceEntity resAfterTx2 = resourceRepository.findById(resourceId).orElseThrow();
        assertThat(resAfterTx2.getStatus()).isEqualTo("RESERVED");

        // Release tx2
        resourceManager.release(resourceId, tx2.toString());
        ResourceEntity resAfterRelease = resourceRepository.findById(resourceId).orElseThrow();
        assertThat(resAfterRelease.getStatus()).isEqualTo("AVAILABLE");
    }

    @Test
    @DisplayName("F. Opportunistic takeover: Expired reservation is reclaimed and taken over by subsequent reserve()")
    void testLeaseExpirationAndOpportunisticTakeover() throws Exception {
        String resourceId = "OPPORTUNISTIC-RES-1";
        UUID tx1 = createDummyTransaction("ORDER-OPP-1");
        UUID tx2 = createDummyTransaction("ORDER-OPP-2");

        // tx1 reserves with short TTL
        resourceManager.reserve(resourceId, tx1.toString(), Duration.ofMillis(80));

        // Wait for lease to expire
        Thread.sleep(120);

        // tx2 attempts reservation on the expired resource
        resourceManager.reserve(resourceId, tx2.toString());

        // Verify tx2 succeeded
        ResourceEntity resource = resourceRepository.findById(resourceId).orElseThrow();
        assertThat(resource.getStatus()).isEqualTo("RESERVED");

        // Verify tx1's reservation was marked EXPIRED
        Optional<ResourceReservationEntity> tx1Res =
                resourceReservationRepository.findByResourceIdAndTransactionId(resourceId, tx1);
        assertThat(tx1Res).isPresent();
        assertThat(tx1Res.get().getStatus()).isEqualTo(ReservationStatus.EXPIRED.name());

        // Verify tx2 has active RESERVED reservation
        Optional<ResourceReservationEntity> tx2Res =
                resourceReservationRepository.findByResourceIdAndTransactionId(resourceId, tx2);
        assertThat(tx2Res).isPresent();
        assertThat(tx2Res.get().getStatus()).isEqualTo(ReservationStatus.RESERVED.name());
        assertThat(tx2Res.get().getExpiresAt()).isAfter(Instant.now().minusSeconds(1));
    }

    @Test
    @DisplayName("G. Active bulk reclamation: reclaimExpired() reclaims only expired reservations and frees resources")
    void testActiveBulkReclamation() throws Exception {
        String res1 = "BULK-RES-1";
        String res2 = "BULK-RES-2";
        String res3 = "BULK-RES-3";

        UUID tx1 = createDummyTransaction("ORDER-BULK-1");
        UUID tx2 = createDummyTransaction("ORDER-BULK-2");
        UUID tx3 = createDummyTransaction("ORDER-BULK-3");

        // tx1 and tx2 with short TTL
        resourceManager.reserve(res1, tx1.toString(), Duration.ofMillis(80));
        resourceManager.reserve(res2, tx2.toString(), Duration.ofMillis(80));

        // tx3 with longer TTL (unexpired)
        resourceManager.reserve(res3, tx3.toString(), Duration.ofMinutes(10));

        // Wait for res1 and res2 to expire
        Thread.sleep(120);

        int reclaimed = resourceManager.reclaimExpired();
        assertThat(reclaimed).isEqualTo(2);

        // res1 and res2 are now AVAILABLE with EXPIRED reservations
        assertThat(resourceRepository.findById(res1).orElseThrow().getStatus()).isEqualTo("AVAILABLE");
        assertThat(resourceRepository.findById(res2).orElseThrow().getStatus()).isEqualTo("AVAILABLE");
        assertThat(resourceReservationRepository.findByResourceIdAndTransactionId(res1, tx1).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.EXPIRED.name());
        assertThat(resourceReservationRepository.findByResourceIdAndTransactionId(res2, tx2).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.EXPIRED.name());

        // res3 remains RESERVED
        assertThat(resourceRepository.findById(res3).orElseThrow().getStatus()).isEqualTo("RESERVED");
        assertThat(resourceReservationRepository.findByResourceIdAndTransactionId(res3, tx3).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.RESERVED.name());
    }

    @Test
    @DisplayName("H. Active lease renewal extends expires_at timestamp successfully")
    void testRenewLeaseActiveReservation() {
        String resourceId = "RENEW-RES-1";
        UUID tx1 = createDummyTransaction("ORDER-RENEW-1");

        resourceManager.reserve(resourceId, tx1.toString(), Duration.ofSeconds(30));

        ResourceReservationEntity initial =
                resourceReservationRepository.findByResourceIdAndTransactionId(resourceId, tx1).orElseThrow();
        Instant initialExpiresAt = initial.getExpiresAt();

        boolean renewed = resourceManager.renewLease(resourceId, tx1.toString(), Duration.ofMinutes(5));
        assertThat(renewed).isTrue();

        ResourceReservationEntity updated =
                resourceReservationRepository.findByResourceIdAndTransactionId(resourceId, tx1).orElseThrow();
        assertThat(updated.getExpiresAt()).isAfter(initialExpiresAt);
        assertThat(updated.getStatus()).isEqualTo(ReservationStatus.RESERVED.name());
    }

    @Test
    @DisplayName("I. Lease renewal rejects expired reservation")
    void testRenewLeaseRejectsExpiredReservation() throws Exception {
        String resourceId = "EXPIRED-RENEW-RES-1";
        UUID tx1 = createDummyTransaction("ORDER-EXP-RENEW-1");

        resourceManager.reserve(resourceId, tx1.toString(), Duration.ofMillis(80));

        // Wait for lease to expire
        Thread.sleep(120);

        boolean renewed = resourceManager.renewLease(resourceId, tx1.toString(), Duration.ofMinutes(5));
        assertThat(renewed).isFalse();

        // Status remains RESERVED (or EXPIRED if reclaimed) and expires_at is not updated to future
        ResourceReservationEntity res =
                resourceReservationRepository.findByResourceIdAndTransactionId(resourceId, tx1).orElseThrow();
        assertThat(res.getExpiresAt()).isBefore(Instant.now());
    }
}
