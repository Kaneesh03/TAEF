package com.taef.server.engine;

import com.taef.core.model.TransactionState;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionEventEntity;
import com.taef.server.persistence.TransactionEventRepository;
import com.taef.server.persistence.TransactionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
class TransactionCoordinatorImplIT {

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
    private TransactionCoordinatorImpl transactionCoordinator;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEventRepository transactionEventRepository;

    @Test
    @DisplayName("1. create persists CREATED + exactly one event null -> CREATED")
    void testCreatePersistsCreatedAndOneEvent() {
        String txId = transactionCoordinator.createTransaction("ORDER-101", List.of("RES-1"));
        UUID uuid = UUID.fromString(txId);

        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getOrderId()).isEqualTo("ORDER-101");
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.CREATED);
        assertThat(entity.getCreatedAt()).isNotNull();
        assertThat(entity.getUpdatedAt()).isNotNull();

        List<TransactionEventEntity> events = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid);
        assertThat(events).hasSize(1);
        TransactionEventEntity event = events.get(0);
        assertThat(event.getFromState()).isNull();
        assertThat(event.getToState()).isEqualTo(TransactionState.CREATED);
        assertThat(event.getReason()).isEqualTo("transaction created");
        assertThat(event.getOccurredAt()).isNotNull();
    }

    @Test
    @DisplayName("2. legal CREATED -> RUNNING updates state + exactly one event with correct from/to")
    void testLegalTransitionUpdatesStateAndEvent() {
        String txId = transactionCoordinator.createTransaction("ORDER-102", List.of());
        UUID uuid = UUID.fromString(txId);

        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "started processing");

        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.RUNNING);

        List<TransactionEventEntity> events = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid);
        assertThat(events).hasSize(2);

        TransactionEventEntity firstEvent = events.get(0);
        assertThat(firstEvent.getFromState()).isNull();
        assertThat(firstEvent.getToState()).isEqualTo(TransactionState.CREATED);

        TransactionEventEntity secondEvent = events.get(1);
        assertThat(secondEvent.getFromState()).isEqualTo(TransactionState.CREATED);
        assertThat(secondEvent.getToState()).isEqualTo(TransactionState.RUNNING);
        assertThat(secondEvent.getReason()).isEqualTo("started processing");
    }

    @Test
    @DisplayName("3. illegal CREATED -> VERIFIED_SUCCESS throws exception, remains CREATED, no new event inserted")
    void testIllegalTransitionThrowsAndDoesNotWrite() {
        String txId = transactionCoordinator.createTransaction("ORDER-103", List.of());
        UUID uuid = UUID.fromString(txId);

        assertThatThrownBy(() -> transactionCoordinator.transitionTo(txId, TransactionState.VERIFIED_SUCCESS, "invalid skip"))
                .isInstanceOf(IllegalTransactionStateException.class);

        TransactionEntity entity = transactionRepository.findById(uuid).orElseThrow();
        assertThat(entity.getCurrentState()).isEqualTo(TransactionState.CREATED);

        List<TransactionEventEntity> events = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getToState()).isEqualTo(TransactionState.CREATED);
    }

    @Test
    @DisplayName("4. nonexistent ID throws NoSuchElementException")
    void testNonexistentIdThrowsNoSuchElementException() {
        String nonExistentId = UUID.randomUUID().toString();

        assertThatThrownBy(() -> transactionCoordinator.getState(nonExistentId))
                .isInstanceOf(NoSuchElementException.class);

        assertThatThrownBy(() -> transactionCoordinator.transitionTo(nonExistentId, TransactionState.RUNNING, "some reason"))
                .isInstanceOf(NoSuchElementException.class);
    }

    @Test
    @DisplayName("5. happy path CREATED -> RUNNING -> IN_DOUBT -> RECOVERY_REQUIRED -> VERIFIED_SUCCESS -> COMPLETED")
    void testHappyPathTransitionsAndHistory() {
        String txId = transactionCoordinator.createTransaction("ORDER-105", List.of("PAYMENT", "INVENTORY"));
        UUID uuid = UUID.fromString(txId);

        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "payment started");
        transactionCoordinator.transitionTo(txId, TransactionState.IN_DOUBT, "timeout waiting for inventory");
        transactionCoordinator.transitionTo(txId, TransactionState.RECOVERY_REQUIRED, "recovery initiated");
        transactionCoordinator.transitionTo(txId, TransactionState.VERIFIED_SUCCESS, "manual check verified ok");
        transactionCoordinator.transitionTo(txId, TransactionState.COMPLETED, "transaction completed successfully");

        assertThat(transactionCoordinator.getState(txId)).isEqualTo(TransactionState.COMPLETED);

        List<TransactionEventEntity> history = transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(uuid);
        assertThat(history).hasSize(6);

        assertThat(history.get(0).getFromState()).isNull();
        assertThat(history.get(0).getToState()).isEqualTo(TransactionState.CREATED);

        assertThat(history.get(1).getFromState()).isEqualTo(TransactionState.CREATED);
        assertThat(history.get(1).getToState()).isEqualTo(TransactionState.RUNNING);

        assertThat(history.get(2).getFromState()).isEqualTo(TransactionState.RUNNING);
        assertThat(history.get(2).getToState()).isEqualTo(TransactionState.IN_DOUBT);

        assertThat(history.get(3).getFromState()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(history.get(3).getToState()).isEqualTo(TransactionState.RECOVERY_REQUIRED);

        assertThat(history.get(4).getFromState()).isEqualTo(TransactionState.RECOVERY_REQUIRED);
        assertThat(history.get(4).getToState()).isEqualTo(TransactionState.VERIFIED_SUCCESS);

        assertThat(history.get(5).getFromState()).isEqualTo(TransactionState.VERIFIED_SUCCESS);
        assertThat(history.get(5).getToState()).isEqualTo(TransactionState.COMPLETED);
    }
}
