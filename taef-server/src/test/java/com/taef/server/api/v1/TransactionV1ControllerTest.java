package com.taef.server.api.v1;

import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.TransactionState;
import com.taef.server.api.v1.dto.CreateTransactionV1Request;
import com.taef.server.api.v1.dto.CreateTransactionV1Response;
import com.taef.server.api.v1.dto.DashboardOverviewResponse;
import com.taef.server.api.v1.dto.ReportAmbiguousV1Request;
import com.taef.server.api.v1.dto.ReportAmbiguousV1Response;
import com.taef.server.api.v1.dto.TransactionListV1Response;
import com.taef.server.api.v1.dto.TransactionStatusV1Response;
import com.taef.server.engine.AutonomousRecoveryPipeline;
import com.taef.server.observability.TransactionAuditService;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import com.taef.server.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TransactionV1ControllerTest {

    private TransactionCoordinator transactionCoordinator;
    private TransactionRepository transactionRepository;
    private AutonomousRecoveryPipeline autonomousRecoveryPipeline;
    private TransactionAuditService transactionAuditService;
    private TransactionV1Controller controller;

    private static final String TENANT_A = "app_tenant_aaa";
    private static final String TENANT_B = "app_tenant_bbb";

    @BeforeEach
    void setUp() {
        transactionCoordinator = Mockito.mock(TransactionCoordinator.class);
        transactionRepository = Mockito.mock(TransactionRepository.class);
        autonomousRecoveryPipeline = Mockito.mock(AutonomousRecoveryPipeline.class);
        transactionAuditService = Mockito.mock(TransactionAuditService.class);

        controller = new TransactionV1Controller(
                transactionCoordinator,
                transactionRepository,
                autonomousRecoveryPipeline,
                transactionAuditService, true
        );

        TenantContext.setCurrentTenant(TENANT_A);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Register transaction with valid reference returns 201 Created and status RUNNING")
    void registerTransaction_valid_returns201() {
        String generatedTxId = UUID.randomUUID().toString();
        when(transactionCoordinator.createTransaction(eq("ORDER-101"), anyList())).thenReturn(generatedTxId);

        ResponseEntity<?> response = controller.registerTransaction(
                new CreateTransactionV1Request("ORDER-101", List.of("RES-1"), List.of("PAYMENT"))
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isInstanceOf(CreateTransactionV1Response.class);

        CreateTransactionV1Response body = (CreateTransactionV1Response) response.getBody();
        assertThat(body.transactionId()).isEqualTo(generatedTxId);
        assertThat(body.externalReferenceId()).isEqualTo("ORDER-101");
        assertThat(body.status()).isEqualTo(TransactionState.RUNNING);

        verify(transactionCoordinator).transitionTo(generatedTxId, TransactionState.RUNNING, "Registered external transaction execution");
    }

    @Test
    @DisplayName("Register transaction with blank reference returns 400 Bad Request")
    void registerTransaction_blankReference_returns400() {
        ResponseEntity<?> response = controller.registerTransaction(
                new CreateTransactionV1Request("", List.of(), List.of())
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("Report ambiguous outcome on owned RUNNING transaction transitions to IN_DOUBT and returns 202 Accepted")
    void reportAmbiguousOutcome_ownedRunning_returns202() {
        UUID txId = UUID.randomUUID();
        TransactionEntity tx = new TransactionEntity(txId, TENANT_A, "ORDER-101", TransactionState.RUNNING, Instant.now(), Instant.now(), 0, null);
        when(transactionRepository.findByTransactionIdAndAppId(txId, TENANT_A)).thenReturn(Optional.of(tx));

        ResponseEntity<?> response = controller.reportAmbiguousOutcome(
                txId.toString(),
                new ReportAmbiguousV1Request("PAYMENT", "504 Gateway Timeout during charge")
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(response.getBody()).isInstanceOf(ReportAmbiguousV1Response.class);

        ReportAmbiguousV1Response body = (ReportAmbiguousV1Response) response.getBody();
        assertThat(body.transactionId()).isEqualTo(txId.toString());
        assertThat(body.status()).isEqualTo(TransactionState.IN_DOUBT);
        assertThat(body.recoveryScheduled()).isTrue();

        verify(transactionCoordinator).transitionTo(txId.toString(), TransactionState.IN_DOUBT, "504 Gateway Timeout during charge");
    }

    @Test
    void disabledWorkerDoesNotPromiseAutomaticRecovery() {
        var manual = new TransactionV1Controller(transactionCoordinator, transactionRepository,
                autonomousRecoveryPipeline, transactionAuditService, false);
        UUID id = UUID.randomUUID();
        var tx = new TransactionEntity(id, TENANT_A, "ORDER-101", TransactionState.IN_DOUBT,
                Instant.now(), Instant.now(), 0, null);
        when(transactionRepository.findByTransactionIdAndAppId(id, TENANT_A)).thenReturn(Optional.of(tx));
        var response = manual.reportAmbiguousOutcome(id.toString(), null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(((ReportAmbiguousV1Response) response.getBody()).recoveryScheduled()).isFalse();
        Mockito.verifyNoInteractions(transactionCoordinator);
    }

    @Test
    void terminalTransactionDoesNotReturnFalseInDoubtStatus() {
        UUID id = UUID.randomUUID();
        var tx = new TransactionEntity(id, TENANT_A, "ORDER-101", TransactionState.COMPLETED,
                Instant.now(), Instant.now(), 0, null);
        when(transactionRepository.findByTransactionIdAndAppId(id, TENANT_A)).thenReturn(Optional.of(tx));
        var response = controller.reportAmbiguousOutcome(id.toString(), null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(((ReportAmbiguousV1Response) response.getBody()).status()).isEqualTo(TransactionState.COMPLETED);
        Mockito.verifyNoInteractions(transactionCoordinator);
    }

    @Test
    @DisplayName("Report ambiguous outcome on another tenant's transaction throws NoSuchElementException (404 Not Found)")
    void reportAmbiguousOutcome_crossTenant_throws404() {
        UUID txId = UUID.randomUUID();
        // Repository returns empty because Tenant A does not own Tenant B's transaction
        when(transactionRepository.findByTransactionIdAndAppId(txId, TENANT_A)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.reportAmbiguousOutcome(
                txId.toString(),
                new ReportAmbiguousV1Request("PAYMENT", "504 Gateway Timeout")
        )).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    @DisplayName("Trigger recovery on owned transaction executes pipeline and returns 200 OK")
    void triggerRecovery_ownedTransaction_returns200() {
        UUID txId = UUID.randomUUID();
        TransactionEntity tx = new TransactionEntity(txId, TENANT_A, "ORDER-101", TransactionState.IN_DOUBT, Instant.now(), Instant.now(), 1, null);
        when(transactionRepository.findByTransactionIdAndAppId(txId, TENANT_A)).thenReturn(Optional.of(tx));

        AutonomousRecoveryPipeline.RecoveryPipelineResult mockResult = new AutonomousRecoveryPipeline.RecoveryPipelineResult(
                txId.toString(),
                TransactionState.IN_DOUBT,
                TransactionState.COMPLETED,
                null,
                null,
                null,
                true,
                "Recovered successfully"
        );
        when(autonomousRecoveryPipeline.processTransaction(txId.toString())).thenReturn(mockResult);

        ResponseEntity<?> response = controller.triggerRecovery(txId.toString());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(mockResult);
    }

    @Test
    @DisplayName("Trigger recovery on another tenant's transaction throws NoSuchElementException (404 Not Found)")
    void triggerRecovery_crossTenant_throws404() {
        UUID txId = UUID.randomUUID();
        when(transactionRepository.findByTransactionIdAndAppId(txId, TENANT_A)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.triggerRecovery(txId.toString()))
                .isInstanceOf(NoSuchElementException.class);
    }

    @Test
    @DisplayName("Get transaction status for owned transaction returns 200 OK with status details")
    void getTransactionStatus_ownedTransaction_returns200() {
        UUID txId = UUID.randomUUID();
        Instant now = Instant.now();
        TransactionEntity tx = new TransactionEntity(txId, TENANT_A, "ORDER-101", TransactionState.COMPLETED, now, now, 0, null);
        when(transactionRepository.findByTransactionIdAndAppId(txId, TENANT_A)).thenReturn(Optional.of(tx));

        ResponseEntity<?> response = controller.getTransactionStatus(txId.toString());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isInstanceOf(TransactionStatusV1Response.class);

        TransactionStatusV1Response body = (TransactionStatusV1Response) response.getBody();
        assertThat(body.transactionId()).isEqualTo(txId.toString());
        assertThat(body.externalReferenceId()).isEqualTo("ORDER-101");
        assertThat(body.appId()).isEqualTo(TENANT_A);
        assertThat(body.status()).isEqualTo(TransactionState.COMPLETED);
    }

    @Test
    @DisplayName("Get transaction status for cross-tenant transaction throws NoSuchElementException (404 Not Found)")
    void getTransactionStatus_crossTenant_throws404() {
        UUID txId = UUID.randomUUID();
        when(transactionRepository.findByTransactionIdAndAppId(txId, TENANT_A)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.getTransactionStatus(txId.toString()))
                .isInstanceOf(NoSuchElementException.class);
    }

    @Test
    @DisplayName("Get transaction audit for owned transaction returns audit timeline")
    void getTransactionAudit_ownedTransaction_returns200() {
        String txId = UUID.randomUUID().toString();
        TransactionAuditService.TransactionAuditResponse mockAudit = new TransactionAuditService.TransactionAuditResponse(
                null, List.of(), null, null, List.of(), List.of()
        );
        when(transactionAuditService.buildAuditTimeline(txId, TENANT_A)).thenReturn(mockAudit);

        ResponseEntity<?> response = controller.getTransactionAudit(txId);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(mockAudit);
    }

    @Test
    @DisplayName("List transactions scopes query to current tenant and returns paginated result")
    void listTransactions_ownedTenant_returnsPaginatedList() {
        UUID txId = UUID.randomUUID();
        Instant now = Instant.now();
        TransactionEntity entity = new TransactionEntity(txId, TENANT_A, "ORDER-555", TransactionState.COMPLETED, now, now, 0, null);
        PageImpl<TransactionEntity> page = new PageImpl<>(List.of(entity), PageRequest.of(0, 10), 1);

        when(transactionRepository.findTransactions(eq(TENANT_A), eq(null), eq(null), any(Pageable.class)))
                .thenReturn(page);

        ResponseEntity<TransactionListV1Response> response = controller.listTransactions(null, null, 0, 10);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        TransactionListV1Response body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.totalElements()).isEqualTo(1);
        assertThat(body.transactions()).hasSize(1);
        assertThat(body.transactions().get(0).transactionId()).isEqualTo(txId.toString());
        assertThat(body.transactions().get(0).orderId()).isEqualTo("ORDER-555");
        assertThat(body.transactions().get(0).recoveryStatus()).isEqualTo("COMPLETED");

        verify(transactionRepository).findTransactions(eq(TENANT_A), eq(null), eq(null), any(Pageable.class));
    }

    @Test
    @DisplayName("List transactions with search and state filter sanitizes and queries repository")
    void listTransactions_withSearchAndState_filtersCorrectly() {
        when(transactionRepository.findTransactions(eq(TENANT_A), eq("IN_DOUBT"), eq("ORDER-99"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));

        ResponseEntity<TransactionListV1Response> response = controller.listTransactions("  ORDER-99  ", "in_doubt", 0, 10);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(transactionRepository).findTransactions(eq(TENANT_A), eq("IN_DOUBT"), eq("ORDER-99"), any(Pageable.class));
    }

    @Test
    @DisplayName("Get overview calculates state counts, waiting, and completed recovery metrics")
    void getOverview_calculatesMetricsCorrectly() {
        List<Object[]> mockCounts = List.of(
                new Object[]{"COMPLETED", 15L},
                new Object[]{"IN_DOUBT", 2L},
                new Object[]{"MANUAL_ESCALATION", 1L},
                new Object[]{"COMPENSATED", 3L},
                new Object[]{"RUNNING", 4L}
        );
        when(transactionRepository.countByStateForApp(TENANT_A)).thenReturn(mockCounts);

        ResponseEntity<DashboardOverviewResponse> response = controller.getOverview();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        DashboardOverviewResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.appId()).isEqualTo(TENANT_A);
        assertThat(body.totalTransactions()).isEqualTo(25L);
        assertThat(body.waitingCount()).isEqualTo(2L);
        assertThat(body.manualEscalationCount()).isEqualTo(1L);
        assertThat(body.recoveredCompletedCount()).isEqualTo(15L);
        assertThat(body.recoveredCompensatedCount()).isEqualTo(3L);
        assertThat(body.runningCount()).isEqualTo(4L);
    }
}
