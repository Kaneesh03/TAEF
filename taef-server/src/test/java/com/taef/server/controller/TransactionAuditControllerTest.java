package com.taef.server.controller;

import com.taef.server.observability.TransactionAuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionAuditControllerTest {

    private TransactionAuditService auditService;
    private TransactionAuditController controller;
    private TransactionAuditService.TransactionAuditResponse stubResponse;
    private boolean throwNotFound = false;

    @BeforeEach
    void setUp() {
        throwNotFound = false;
        stubResponse = null;

        auditService = new TransactionAuditService(null, null, null, null, null, null) {
            @Override
            public TransactionAuditResponse buildAuditTimeline(String transactionId) {
                if (throwNotFound) {
                    throw new NoSuchElementException("transaction not found");
                }
                return stubResponse;
            }
        };

        controller = new TransactionAuditController(auditService);
    }

    @Test
    @DisplayName("GET /transactions/{id}/audit returns 200 OK with full audit response payload")
    void getTransactionAudit_returns200Ok() {
        String txId = UUID.randomUUID().toString();
        Instant now = Instant.now();

        stubResponse = new TransactionAuditService.TransactionAuditResponse(
                new TransactionAuditService.TransactionSummary(txId, "ORDER-1", "COMPLETED", 0, null, now, now),
                List.of(new TransactionAuditService.TimelineEntry(now, "TRANSACTION_CREATED", "RECORDED_FACT", "Created", Map.of())),
                new TransactionAuditService.DerivedFusionSnapshot(true, "COMMITTED", 0.95, Map.of("COMMITTED", 0.95), 1, "Derived"),
                new TransactionAuditService.DerivedDecisionSnapshot(true, "VERIFY_SUCCESS", 0.95, 0.80, "Reason", false, "Derived"),
                List.of(), List.of()
        );

        ResponseEntity<TransactionAuditService.TransactionAuditResponse> response =
                controller.getTransactionAudit(txId);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().transaction().transactionId()).isEqualTo(txId);
        assertThat(response.getBody().timeline()).hasSize(1);
        assertThat(response.getBody().latestFusion().available()).isTrue();
    }

    @Test
    @DisplayName("GET /transactions/{id}/audit propagates NoSuchElementException for missing transaction")
    void getTransactionAudit_missingTransaction_propagatesException() {
        throwNotFound = true;
        String missingId = UUID.randomUUID().toString();

        assertThatThrownBy(() -> controller.getTransactionAudit(missingId))
                .isInstanceOf(NoSuchElementException.class)
                .hasMessageContaining("transaction not found");
    }
}
