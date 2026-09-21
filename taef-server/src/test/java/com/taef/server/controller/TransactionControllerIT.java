package com.taef.server.controller;

import com.taef.core.model.TransactionState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class TransactionControllerIT {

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

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    private String baseUrl() {
        return "http://localhost:" + port + "/transactions";
    }

    @Test
    @DisplayName("Create transaction returns 201 Created")
    void testCreateTransaction() {
        var request = new TransactionController.CreateTransactionRequest("ORDER-001", List.of("PAYMENT-001", "INVENTORY-001"));
        ResponseEntity<TransactionController.CreateTransactionResponse> response =
                restTemplate.postForEntity(baseUrl(), request, TransactionController.CreateTransactionResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().transactionId()).isNotBlank();
        assertThat(response.getBody().state()).isEqualTo(TransactionState.CREATED);
    }

    @Test
    @DisplayName("Transition transaction returns 200 OK")
    void testTransitionTransaction() {
        var createRequest = new TransactionController.CreateTransactionRequest("ORDER-002", List.of());
        ResponseEntity<TransactionController.CreateTransactionResponse> createResponse =
                restTemplate.postForEntity(baseUrl(), createRequest, TransactionController.CreateTransactionResponse.class);

        assertThat(createResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String txId = createResponse.getBody().transactionId();

        var transitionRequest = new TransactionController.TransitionRequest(TransactionState.RUNNING, "payment request started");
        ResponseEntity<TransactionController.TransitionResponse> transitionResponse =
                restTemplate.postForEntity(baseUrl() + "/" + txId + "/transition", transitionRequest, TransactionController.TransitionResponse.class);

        assertThat(transitionResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(transitionResponse.getBody()).isNotNull();
        assertThat(transitionResponse.getBody().transactionId()).isEqualTo(txId);
        assertThat(transitionResponse.getBody().state()).isEqualTo(TransactionState.RUNNING);
    }

    @Test
    @DisplayName("Get transaction returns 200 OK with history in order")
    void testGetTransaction() {
        var createRequest = new TransactionController.CreateTransactionRequest("ORDER-003", List.of());
        ResponseEntity<TransactionController.CreateTransactionResponse> createResponse =
                restTemplate.postForEntity(baseUrl(), createRequest, TransactionController.CreateTransactionResponse.class);
        String txId = createResponse.getBody().transactionId();

        var transitionRequest = new TransactionController.TransitionRequest(TransactionState.RUNNING, "started");
        restTemplate.postForEntity(baseUrl() + "/" + txId + "/transition", transitionRequest, TransactionController.TransitionResponse.class);

        ResponseEntity<TransactionController.TransactionDetailsResponse> getResponse =
                restTemplate.getForEntity(baseUrl() + "/" + txId, TransactionController.TransactionDetailsResponse.class);

        assertThat(getResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(getResponse.getBody()).isNotNull();
        assertThat(getResponse.getBody().transactionId()).isEqualTo(txId);
        assertThat(getResponse.getBody().state()).isEqualTo(TransactionState.RUNNING);
        assertThat(getResponse.getBody().history()).hasSize(2);
        assertThat(getResponse.getBody().history().get(0).fromState()).isNull();
        assertThat(getResponse.getBody().history().get(0).toState()).isEqualTo(TransactionState.CREATED);
        assertThat(getResponse.getBody().history().get(1).fromState()).isEqualTo(TransactionState.CREATED);
        assertThat(getResponse.getBody().history().get(1).toState()).isEqualTo(TransactionState.RUNNING);
    }

    @Test
    @DisplayName("Illegal transition returns 409 Conflict")
    void testIllegalTransitionReturns409() {
        var createRequest = new TransactionController.CreateTransactionRequest("ORDER-004", List.of());
        ResponseEntity<TransactionController.CreateTransactionResponse> createResponse =
                restTemplate.postForEntity(baseUrl(), createRequest, TransactionController.CreateTransactionResponse.class);
        String txId = createResponse.getBody().transactionId();

        var illegalRequest = new TransactionController.TransitionRequest(TransactionState.COMPLETED, "invalid skip to completed");
        ResponseEntity<Map> conflictResponse =
                restTemplate.postForEntity(baseUrl() + "/" + txId + "/transition", illegalRequest, Map.class);

        assertThat(conflictResponse.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflictResponse.getBody()).isNotNull();
        assertThat(conflictResponse.getBody()).containsKey("error");
    }

    @Test
    @DisplayName("Nonexistent transaction returns 404 Not Found")
    void testNonexistentTransactionReturns404() {
        String randomId = UUID.randomUUID().toString();

        ResponseEntity<Map> notFoundGet = restTemplate.getForEntity(baseUrl() + "/" + randomId, Map.class);
        assertThat(notFoundGet.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFoundGet.getBody()).isNotNull();
        assertThat(notFoundGet.getBody().get("error")).isEqualTo("transaction not found");

        var transitionRequest = new TransactionController.TransitionRequest(TransactionState.RUNNING, "test");
        ResponseEntity<Map> notFoundTransition =
                restTemplate.postForEntity(baseUrl() + "/" + randomId + "/transition", transitionRequest, Map.class);
        assertThat(notFoundTransition.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFoundTransition.getBody()).isNotNull();
        assertThat(notFoundTransition.getBody().get("error")).isEqualTo("transaction not found");
    }
}
