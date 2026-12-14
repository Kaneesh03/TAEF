package com.taef.server.persistence;

import com.taef.core.model.TransactionState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@org.hibernate.annotations.DynamicUpdate
@Table(name = "transactions")
public class TransactionEntity {

    @Id
    @Column(name = "transaction_id", nullable = false)
    private UUID transactionId;

    @Column(name = "order_id", nullable = false, length = 100)
    private String orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "current_state", nullable = false, length = 30)
    private TransactionState currentState;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "retry_count", nullable = false)
    private int retryCount = 0;

    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    @Column(name = "app_id", length = 50)
    private String appId = "default_app";

    @Column(name = "reliability_learned", nullable = false)
    private boolean reliabilityLearned = false;

    @Column(name = "payment_source", length = 100, updatable = false)
    private String paymentSource;
    @Column(name = "inventory_source", length = 100, updatable = false)
    private String inventorySource;
    @Column(name = "order_source", length = 100, updatable = false)
    private String orderSource;
    @Column(name = "evidence_batch")
    private UUID evidenceBatch;

    public void bindCheckout(String payment, String inventory, String order) {
        paymentSource = payment;
        inventorySource = inventory;
        orderSource = order;
    }

    public boolean requiresCheckoutAuthority() {
        // Unbound historical tenant records must not silently fall back to voting.
        return paymentSource != null || !"default_app".equals(appId);
    }

    public String getPaymentSource() { return paymentSource; }
    public String getInventorySource() { return inventorySource; }
    public String getOrderSource() { return orderSource; }
    public UUID getEvidenceBatch() { return evidenceBatch; }
    public void setEvidenceBatch(UUID batch) { evidenceBatch = batch; }

    public TransactionEntity() {
    }

    public TransactionEntity(UUID transactionId, String orderId, TransactionState currentState, Instant createdAt, Instant updatedAt) {
        this(transactionId, "default_app", orderId, currentState, createdAt, updatedAt, 0, null);
    }

    public TransactionEntity(UUID transactionId, String orderId, TransactionState currentState, Instant createdAt, Instant updatedAt, int retryCount, Instant nextRetryAt) {
        this(transactionId, "default_app", orderId, currentState, createdAt, updatedAt, retryCount, nextRetryAt);
    }

    public TransactionEntity(UUID transactionId, String appId, String orderId, TransactionState currentState, Instant createdAt, Instant updatedAt, int retryCount, Instant nextRetryAt) {
        this.transactionId = transactionId;
        this.appId = appId != null && !appId.isBlank() ? appId : "default_app";
        this.orderId = orderId;
        this.currentState = currentState;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.retryCount = retryCount;
        this.nextRetryAt = nextRetryAt;
    }

    public String getAppId() {
        return appId;
    }

    public void setAppId(String appId) {
        this.appId = appId != null && !appId.isBlank() ? appId : "default_app";
    }

    public UUID getTransactionId() {
        return transactionId;
    }

    public void setTransactionId(UUID transactionId) {
        this.transactionId = transactionId;
    }

    public String getOrderId() {
        return orderId;
    }

    public void setOrderId(String orderId) {
        this.orderId = orderId;
    }

    public TransactionState getCurrentState() {
        return currentState;
    }

    public void setCurrentState(TransactionState currentState) {
        this.currentState = currentState;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public void setRetryCount(int retryCount) {
        this.retryCount = retryCount;
    }

    public Instant getNextRetryAt() {
        return nextRetryAt;
    }

    public void setNextRetryAt(Instant nextRetryAt) {
        this.nextRetryAt = nextRetryAt;
    }

    public boolean isReliabilityLearned() {
        return reliabilityLearned;
    }

    public void setReliabilityLearned(boolean reliabilityLearned) {
        this.reliabilityLearned = reliabilityLearned;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        TransactionEntity that = (TransactionEntity) o;
        return Objects.equals(transactionId, that.transactionId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(transactionId);
    }
}
