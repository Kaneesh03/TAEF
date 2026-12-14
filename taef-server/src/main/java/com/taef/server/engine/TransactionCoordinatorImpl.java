package com.taef.server.engine;

import com.taef.core.engine.StateTransitionValidator;
import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.TransactionState;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionEventEntity;
import com.taef.server.persistence.TransactionEventRepository;
import com.taef.server.persistence.TransactionRepository;
import com.taef.server.participant.ParticipantConfigRepository;
import com.taef.server.participant.ParticipantConfigEntity;
import com.taef.server.security.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import com.taef.core.engine.ResourceManager;
import java.util.NoSuchElementException;
import java.util.UUID;

@Service
public class TransactionCoordinatorImpl implements TransactionCoordinator {

    private final TransactionRepository transactionRepository;
    private final TransactionEventRepository transactionEventRepository;
    private final ResourceManager resourceManager;
    private final ParticipantConfigRepository participants;

    public TransactionCoordinatorImpl(TransactionRepository transactionRepository,
                                    TransactionEventRepository transactionEventRepository,
                                    ResourceManager resourceManager,
                                    ParticipantConfigRepository participants) {
        this.participants = participants;
        this.transactionRepository = transactionRepository;
        this.transactionEventRepository = transactionEventRepository;
        this.resourceManager = resourceManager;
    }

    @Override
    @Transactional
    public String createTransaction(String orderId, List<String> resourceIds) {
        String tenantId = TenantContext.isPresent()
                ? TenantContext.getCurrentTenant()
                : "default_app";
        return createTransaction(tenantId, orderId, resourceIds);
    }

    @Transactional
    public String createTransaction(String appId, String orderId, List<String> resourceIds) {
        UUID transactionId = UUID.randomUUID();
        Instant now = Instant.now();
        String effectiveAppId = (appId != null && !appId.isBlank()) ? appId.trim() : "default_app";

        TransactionEntity entity = new TransactionEntity(
                transactionId,
                effectiveAppId,
                orderId,
                TransactionState.CREATED,
                now,
                now,
                0,
                null
        );
        if (TenantContext.isPresent() || !"default_app".equals(effectiveAppId)) {
            var ids = participants.findByAppId(effectiveAppId).stream()
                    .map(ParticipantConfigEntity::getParticipantId).toList();
            entity.bindCheckout(authority(effectiveAppId, ids, "PAYMENT", "payment_gateway"),
                    authority(effectiveAppId, ids, "INVENTORY", "inventory_service"),
                    authority(effectiveAppId, ids, "ORDER", "order_service"));
        }
        transactionRepository.save(entity);

        TransactionEventEntity event = new TransactionEventEntity(
                transactionId,
                null,
                TransactionState.CREATED,
                "transaction created",
                now
        );
        transactionEventRepository.save(event);

        if (resourceManager != null && resourceIds != null && !resourceIds.isEmpty()) {
            String txIdStr = transactionId.toString();
            for (String resId : resourceIds) {
                resourceManager.reserve(resId, txIdStr);
            }
        }

        return transactionId.toString();
    }

    static String authority(String appId, List<String> ids, String role, String alias) {
        if (ids.isEmpty()) return role;
        var matches = ids.stream().filter(id -> role.equalsIgnoreCase(id) || alias.equalsIgnoreCase(id)).toList();
        if (matches.size() != 1 || appId.length() + 1 + matches.getFirst().length() > 100) {
            throw new IllegalTransactionStateException("Configure exactly one " + role + " authority for this app.");
        }
        return appId + ":" + matches.getFirst();
    }

    @Override
    @Transactional
    public void transitionTo(String transactionId, TransactionState newState, String reason) {
        UUID uuid = parseUuid(transactionId);

        TransactionEntity entity = transactionRepository.findById(uuid)
                .orElseThrow(() -> new NoSuchElementException("transaction not found"));

        if (!StateTransitionValidator.isLegal(entity.getCurrentState(), newState)) {
            throw new IllegalTransactionStateException(
                    "Illegal transition from " + entity.getCurrentState() + " to " + newState
            );
        }

        TransactionState fromState = entity.getCurrentState();
        Instant now = Instant.now();

        entity.setCurrentState(newState);
        entity.setUpdatedAt(now);
        transactionRepository.save(entity);

        TransactionEventEntity event = new TransactionEventEntity(
                uuid,
                fromState,
                newState,
                reason,
                now
        );
        transactionEventRepository.save(event);
    }

    @Override
    @Transactional(readOnly = true)
    public TransactionState getState(String transactionId) {
        UUID uuid = parseUuid(transactionId);
        return transactionRepository.findById(uuid)
                .map(TransactionEntity::getCurrentState)
                .orElseThrow(() -> new NoSuchElementException("transaction not found"));
    }

    private UUID parseUuid(String transactionId) {
        try {
            return UUID.fromString(transactionId);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new NoSuchElementException("transaction not found");
        }
    }
}
