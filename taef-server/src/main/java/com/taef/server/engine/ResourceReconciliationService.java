package com.taef.server.engine;

import com.taef.core.engine.ResourceReconciler;
import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.ReconciliationStatus;
import com.taef.core.model.ResourceReconciliationResult;
import com.taef.core.model.TransactionState;
import com.taef.server.persistence.ResourceReservationEntity;
import com.taef.server.persistence.ResourceReservationRepository;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * Server-side orchestration service that coordinates resource reconciliation
 * and drives transaction terminal state transitions upon successful commit or release.
 */
@Service
public class ResourceReconciliationService {

    private final TransactionRepository transactionRepository;
    private final ResourceReservationRepository resourceReservationRepository;
    private final ResourceReconciler resourceReconciler;
    private final TransactionCoordinator transactionCoordinator;

    public ResourceReconciliationService(
            TransactionRepository transactionRepository,
            ResourceReservationRepository resourceReservationRepository,
            ResourceReconciler resourceReconciler,
            TransactionCoordinator transactionCoordinator) {
        this.transactionRepository = transactionRepository;
        this.resourceReservationRepository = resourceReservationRepository;
        this.resourceReconciler = resourceReconciler;
        this.transactionCoordinator = transactionCoordinator;
    }

    @Transactional
    public ReconciliationExecutionResult reconcile(String transactionId) {
        UUID uuid = parseUuid(transactionId);

        TransactionEntity entity = transactionRepository.findById(uuid)
                .orElseThrow(() -> new NoSuchElementException("transaction not found"));

        TransactionState stateBefore = entity.getCurrentState();

        // Phase 6.1: only fetch RESERVED reservations — skip already COMMITTED or RELEASED
        List<ResourceReservationEntity> reservations =
                resourceReservationRepository.findByTransactionIdAndStatus(uuid, "RESERVED");
        List<String> resourceIds = reservations.stream()
                .map(ResourceReservationEntity::getResourceId)
                .distinct()
                .toList();

        ResourceReconciliationResult reconciliationResult =
                resourceReconciler.reconcile(transactionId, stateBefore, resourceIds);

        TransactionState stateAfter = stateBefore;

        if (reconciliationResult.status() == ReconciliationStatus.RECONCILED) {
            if (stateBefore == TransactionState.VERIFIED_SUCCESS) {
                transactionCoordinator.transitionTo(
                        transactionId,
                        TransactionState.COMPLETED,
                        "Reconciliation committed " + reconciliationResult.reservationsProcessed() + " resource reservation(s)"
                );
                stateAfter = TransactionState.COMPLETED;
            } else if (stateBefore == TransactionState.VERIFIED_FAILURE) {
                transactionCoordinator.transitionTo(
                        transactionId,
                        TransactionState.COMPENSATED,
                        "Reconciliation released " + reconciliationResult.reservationsProcessed() + " resource reservation(s)"
                );
                stateAfter = TransactionState.COMPENSATED;
            }
        }

        return new ReconciliationExecutionResult(
                transactionId,
                stateBefore,
                stateAfter,
                reconciliationResult.status(),
                reconciliationResult.reservationsProcessed(),
                reconciliationResult.message()
        );
    }

    private UUID parseUuid(String transactionId) {
        try {
            return UUID.fromString(transactionId);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new NoSuchElementException("transaction not found");
        }
    }

    public record ReconciliationExecutionResult(
            String transactionId,
            TransactionState stateBefore,
            TransactionState stateAfter,
            ReconciliationStatus status,
            int reservationsProcessed,
            String message
    ) {}
}
