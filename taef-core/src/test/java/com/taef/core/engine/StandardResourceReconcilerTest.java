package com.taef.core.engine;

import com.taef.core.model.ReconciliationStatus;
import com.taef.core.model.ResourceReconciliationResult;
import com.taef.core.model.TransactionState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StandardResourceReconcilerTest {

    private MockResourceManager mockResourceManager;
    private StandardResourceReconciler reconciler;

    @BeforeEach
    void setUp() {
        mockResourceManager = new MockResourceManager();
        reconciler = new StandardResourceReconciler(mockResourceManager);
    }

    @Test
    @DisplayName("Constructor throws NullPointerException when resourceManager is null")
    void constructorNullResourceManager() {
        assertThrows(NullPointerException.class, () -> new StandardResourceReconciler(null));
    }

    @Test
    @DisplayName("reconcile throws NullPointerException when transactionId is null")
    void reconcileNullTransactionId() {
        assertThrows(NullPointerException.class, () -> reconciler.reconcile(null, TransactionState.VERIFIED_SUCCESS, List.of("RES-1")));
    }

    @Test
    @DisplayName("reconcile throws NullPointerException when state is null")
    void reconcileNullState() {
        assertThrows(NullPointerException.class, () -> reconciler.reconcile("TX-1", null, List.of("RES-1")));
    }

    @Test
    @DisplayName("VERIFIED_SUCCESS commits all reservations and returns RECONCILED")
    void testVerifiedSuccessCommitsAll() {
        List<String> resources = List.of("RES-PAYMENT", "RES-INVENTORY", "RES-ORDER");
        ResourceReconciliationResult result = reconciler.reconcile("TX-100", TransactionState.VERIFIED_SUCCESS, resources);

        assertEquals(ReconciliationStatus.RECONCILED, result.status());
        assertEquals(3, result.reservationsProcessed());
        assertEquals("TX-100", result.transactionId());
        assertTrue(result.message().contains("committed 3"));
        assertEquals(List.of("RES-PAYMENT", "RES-INVENTORY", "RES-ORDER"), mockResourceManager.committedResources);
        assertTrue(mockResourceManager.releasedResources.isEmpty());
    }

    @Test
    @DisplayName("VERIFIED_SUCCESS with null or empty resourceIds returns RECONCILED with 0 processed")
    void testVerifiedSuccessEmptyResources() {
        ResourceReconciliationResult resultNull = reconciler.reconcile("TX-101", TransactionState.VERIFIED_SUCCESS, null);
        assertEquals(ReconciliationStatus.RECONCILED, resultNull.status());
        assertEquals(0, resultNull.reservationsProcessed());

        ResourceReconciliationResult resultEmpty = reconciler.reconcile("TX-102", TransactionState.VERIFIED_SUCCESS, List.of());
        assertEquals(ReconciliationStatus.RECONCILED, resultEmpty.status());
        assertEquals(0, resultEmpty.reservationsProcessed());

        assertTrue(mockResourceManager.committedResources.isEmpty());
    }

    @Test
    @DisplayName("VERIFIED_SUCCESS handles commit failure by stopping and returning FAILED with partial count")
    void testVerifiedSuccessCommitFailure() {
        mockResourceManager.failOnResource = "RES-FAIL";
        List<String> resources = List.of("RES-1", "RES-FAIL", "RES-3");

        ResourceReconciliationResult result = reconciler.reconcile("TX-103", TransactionState.VERIFIED_SUCCESS, resources);

        assertEquals(ReconciliationStatus.FAILED, result.status());
        assertEquals(1, result.reservationsProcessed());
        assertTrue(result.message().contains("Failed to commit resource reservation for RES-FAIL"));
        assertEquals(List.of("RES-1"), mockResourceManager.committedResources);
    }

    @Test
    @DisplayName("VERIFIED_FAILURE releases all reservations and returns RECONCILED")
    void testVerifiedFailureReleasesAll() {
        List<String> resources = List.of("RES-PAYMENT", "RES-INVENTORY");
        ResourceReconciliationResult result = reconciler.reconcile("TX-200", TransactionState.VERIFIED_FAILURE, resources);

        assertEquals(ReconciliationStatus.RECONCILED, result.status());
        assertEquals(2, result.reservationsProcessed());
        assertEquals("TX-200", result.transactionId());
        assertTrue(result.message().contains("released 2"));
        assertEquals(List.of("RES-PAYMENT", "RES-INVENTORY"), mockResourceManager.releasedResources);
        assertTrue(mockResourceManager.committedResources.isEmpty());
    }

    @Test
    @DisplayName("VERIFIED_FAILURE with null or empty resourceIds returns RECONCILED with 0 processed")
    void testVerifiedFailureEmptyResources() {
        ResourceReconciliationResult resultNull = reconciler.reconcile("TX-201", TransactionState.VERIFIED_FAILURE, null);
        assertEquals(ReconciliationStatus.RECONCILED, resultNull.status());
        assertEquals(0, resultNull.reservationsProcessed());

        ResourceReconciliationResult resultEmpty = reconciler.reconcile("TX-202", TransactionState.VERIFIED_FAILURE, List.of());
        assertEquals(ReconciliationStatus.RECONCILED, resultEmpty.status());
        assertEquals(0, resultEmpty.reservationsProcessed());

        assertTrue(mockResourceManager.releasedResources.isEmpty());
    }

    @Test
    @DisplayName("VERIFIED_FAILURE handles release failure by stopping and returning FAILED with partial count")
    void testVerifiedFailureReleaseFailure() {
        mockResourceManager.failOnResource = "RES-FAIL";
        List<String> resources = List.of("RES-1", "RES-FAIL", "RES-3");

        ResourceReconciliationResult result = reconciler.reconcile("TX-203", TransactionState.VERIFIED_FAILURE, resources);

        assertEquals(ReconciliationStatus.FAILED, result.status());
        assertEquals(1, result.reservationsProcessed());
        assertTrue(result.message().contains("Failed to release resource reservation for RES-FAIL"));
        assertEquals(List.of("RES-1"), mockResourceManager.releasedResources);
    }

    @Test
    @DisplayName("COMPLETED state returns ALREADY_RECONCILED without calling ResourceManager")
    void testCompletedStateReturnsAlreadyReconciled() {
        ResourceReconciliationResult result = reconciler.reconcile("TX-300", TransactionState.COMPLETED, List.of("RES-1"));

        assertEquals(ReconciliationStatus.ALREADY_RECONCILED, result.status());
        assertEquals(0, result.reservationsProcessed());
        assertTrue(result.message().contains("already reconciled in terminal state: COMPLETED"));
        assertTrue(mockResourceManager.committedResources.isEmpty());
        assertTrue(mockResourceManager.releasedResources.isEmpty());
    }

    @Test
    @DisplayName("COMPENSATED state returns ALREADY_RECONCILED without calling ResourceManager")
    void testCompensatedStateReturnsAlreadyReconciled() {
        ResourceReconciliationResult result = reconciler.reconcile("TX-301", TransactionState.COMPENSATED, List.of("RES-1"));

        assertEquals(ReconciliationStatus.ALREADY_RECONCILED, result.status());
        assertEquals(0, result.reservationsProcessed());
        assertTrue(result.message().contains("already reconciled in terminal state: COMPENSATED"));
        assertTrue(mockResourceManager.committedResources.isEmpty());
        assertTrue(mockResourceManager.releasedResources.isEmpty());
    }

    @ParameterizedTest
    @EnumSource(value = TransactionState.class, names = {"CREATED", "RUNNING", "IN_DOUBT", "RECOVERY_REQUIRED", "MANUAL_ESCALATION"})
    @DisplayName("Non-reconcilable states return NOT_APPLICABLE without calling ResourceManager")
    void testNonReconcilableStatesReturnNotApplicable(TransactionState state) {
        ResourceReconciliationResult result = reconciler.reconcile("TX-400", state, List.of("RES-1"));

        assertEquals(ReconciliationStatus.NOT_APPLICABLE, result.status());
        assertEquals(0, result.reservationsProcessed());
        assertTrue(result.message().contains("is not ready for reconciliation"));
        assertTrue(mockResourceManager.committedResources.isEmpty());
        assertTrue(mockResourceManager.releasedResources.isEmpty());
    }

    private static class MockResourceManager implements ResourceManager {
        List<String> reservedResources = new ArrayList<>();
        List<String> committedResources = new ArrayList<>();
        List<String> releasedResources = new ArrayList<>();
        String failOnResource = null;

        @Override
        public void reserve(String resourceId, String transactionId) {
            if (resourceId.equals(failOnResource)) {
                throw new RuntimeException("Mock reserve failed for " + resourceId);
            }
            reservedResources.add(resourceId);
        }

        @Override
        public void commit(String resourceId, String transactionId) {
            if (resourceId.equals(failOnResource)) {
                throw new RuntimeException("Mock commit failed for " + resourceId);
            }
            committedResources.add(resourceId);
        }

        @Override
        public void release(String resourceId, String transactionId) {
            if (resourceId.equals(failOnResource)) {
                throw new RuntimeException("Mock release failed for " + resourceId);
            }
            releasedResources.add(resourceId);
        }
    }
}
