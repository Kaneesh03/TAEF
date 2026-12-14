package com.taef.server.recovery;

import com.taef.core.model.RecoveryDecisionType;
import com.taef.server.participant.ParticipantConfigEntity;
import com.taef.server.participant.ParticipantConfigRepository;
import com.taef.server.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ParticipantRecoveryDispatcherTest {

    private ParticipantConfigRepository repository;
    private RestClient restClient;
    private RestClient.RequestBodyUriSpec uriSpec;
    private RestClient.RequestBodySpec bodySpec;
    private RestClient.ResponseSpec responseSpec;

    private ParticipantRecoveryDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        repository = mock(ParticipantConfigRepository.class);
        restClient = mock(RestClient.class);
        uriSpec = mock(RestClient.RequestBodyUriSpec.class);
        bodySpec = mock(RestClient.RequestBodySpec.class);
        responseSpec = mock(RestClient.ResponseSpec.class);

        when(restClient.post()).thenReturn(uriSpec);
        when(uriSpec.uri(anyString())).thenReturn(bodySpec);
        when(bodySpec.contentType(any(MediaType.class))).thenReturn(bodySpec);
        when(bodySpec.header(anyString(), anyString())).thenReturn(bodySpec);
        when(bodySpec.body(any(Object.class))).thenReturn(bodySpec);
        when(bodySpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.toEntity(ParticipantRecoveryDispatcher.Acknowledgement.class))
                .thenReturn(org.springframework.http.ResponseEntity.noContent().build());

        dispatcher = new ParticipantRecoveryDispatcher(repository, restClient);
        TenantContext.clear(); // Ensure clean decoupled state
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void finalAcknowledgementMustMatchActionAndKey() {
        var command = new ParticipantRecoveryCommand("app", "tx", "payment", ParticipantRecoveryAction.CONFIRM, "key");
        assertTrue(new ParticipantRecoveryDispatcher.Acknowledgement("key", "CONFIRM", "COMMITTED").matches(command));
        assertFalse(new ParticipantRecoveryDispatcher.Acknowledgement("different", "CONFIRM", "SUCCESS").matches(command));
        assertFalse(new ParticipantRecoveryDispatcher.Acknowledgement("key", "CANCEL", "SUCCESS").matches(command));
        assertFalse(new ParticipantRecoveryDispatcher.Acknowledgement("key", "CONFIRM", "PENDING").matches(command));
    }

    @Test
    void acceptedOrRedirectedIsNotFinal() {
        var config = new ParticipantConfigEntity("app", "payment", "http://localhost", "/status",
                "/action", "CONFIRM", .95, 3000);
        for (int status : new int[]{200, 202, 302}) {
            when(responseSpec.toEntity(ParticipantRecoveryDispatcher.Acknowledgement.class))
                    .thenReturn(org.springframework.http.ResponseEntity.status(status).build());
            var result = dispatcher.dispatchForParticipant(config, "app", "tx", RecoveryDecisionType.VERIFY_SUCCESS);
            assertFalse(result.success());
            assertEquals(status, result.httpStatusCode());
        }
    }

    @Test
    @DisplayName("Idempotency key format is deterministic and stable across calls")
    void buildIdempotencyKey_isDeterministic() {
        String key1 = dispatcher.buildIdempotencyKey("shop_app", "tx-987", "inventory", ParticipantRecoveryAction.CONFIRM);
        String key2 = dispatcher.buildIdempotencyKey("shop_app", "tx-987", "inventory", ParticipantRecoveryAction.CONFIRM);

        assertEquals("taef-rec-shop_app-tx-987-inventory-confirm", key1);
        assertEquals(key1, key2);
    }

    @Test
    @DisplayName("VERIFY_SUCCESS dispatches CONFIRM action with idempotency key")
    void dispatchRecovery_verifySuccess_dispatchesConfirm() {
        ParticipantConfigEntity config = new ParticipantConfigEntity(
                "shop_app",
                "payment_gateway",
                "https://api.payment.com",
                "/status",
                "/orders/{transactionId}/recovery",
                "CONFIRM,CANCEL",
                0.9,
                3000
        );

        when(repository.findByAppId("shop_app")).thenReturn(List.of(config));

        List<ParticipantRecoveryResult> results = dispatcher.dispatchRecovery(
                "shop_app", "tx-123", RecoveryDecisionType.VERIFY_SUCCESS
        );

        assertEquals(1, results.size());
        ParticipantRecoveryResult res = results.get(0);
        assertTrue(res.success());
        assertEquals("payment_gateway", res.participantId());
        assertEquals(ParticipantRecoveryAction.CONFIRM, res.action());
        assertEquals("taef-rec-shop_app-tx-123-payment_gateway-confirm", res.idempotencyKey());
        assertEquals(204, res.httpStatusCode());

        verify(uriSpec).uri("https://api.payment.com/orders/tx-123/recovery");
        verify(bodySpec).header("Idempotency-Key", "taef-rec-shop_app-tx-123-payment_gateway-confirm");
        verify(bodySpec).header("X-TAEF-Tenant", "shop_app");
    }

    @Test
    @DisplayName("VERIFY_FAILURE dispatches CANCEL action when supported")
    void dispatchRecovery_verifyFailure_dispatchesCancel() {
        ParticipantConfigEntity config = new ParticipantConfigEntity(
                "shop_app",
                "inventory",
                "https://api.inventory.com",
                "/status",
                "/reservations/{transactionId}/cancel",
                "CONFIRM,CANCEL",
                0.85,
                3000
        );

        when(repository.findByAppId("shop_app")).thenReturn(List.of(config));

        List<ParticipantRecoveryResult> results = dispatcher.dispatchRecovery(
                "shop_app", "tx-456", RecoveryDecisionType.VERIFY_FAILURE
        );

        assertEquals(1, results.size());
        ParticipantRecoveryResult res = results.get(0);
        assertTrue(res.success());
        assertEquals(ParticipantRecoveryAction.CANCEL, res.action());
        assertEquals("taef-rec-shop_app-tx-456-inventory-cancel", res.idempotencyKey());
    }

    @Test
    @DisplayName("VERIFY_FAILURE falls back to COMPENSATE if CANCEL is not supported")
    void dispatchRecovery_verifyFailure_fallsBackToCompensate() {
        ParticipantConfigEntity config = new ParticipantConfigEntity(
                "shop_app",
                "ledger",
                "https://api.ledger.com",
                "/status",
                "/compensate",
                "COMPENSATE",
                0.95,
                3000
        );

        when(repository.findByAppId("shop_app")).thenReturn(List.of(config));

        List<ParticipantRecoveryResult> results = dispatcher.dispatchRecovery(
                "shop_app", "tx-789", RecoveryDecisionType.VERIFY_FAILURE
        );

        assertEquals(1, results.size());
        ParticipantRecoveryResult res = results.get(0);
        assertTrue(res.success());
        assertEquals(ParticipantRecoveryAction.COMPENSATE, res.action());
        assertEquals("taef-rec-shop_app-tx-789-ledger-compensate", res.idempotencyKey());
    }

    @Test
    @DisplayName("Action not in participant contract fails validation without making network call")
    void dispatchRecovery_unsupportedAction_failsValidation() {
        // Participant only supports CANCEL
        ParticipantConfigEntity config = new ParticipantConfigEntity(
                "shop_app",
                "read_or_cancel_only",
                "https://api.service.com",
                "/status",
                "/cancel",
                "CANCEL",
                0.8,
                3000
        );

        when(repository.findByAppId("shop_app")).thenReturn(List.of(config));

        // Decision requires CONFIRM
        List<ParticipantRecoveryResult> results = dispatcher.dispatchRecovery(
                "shop_app", "tx-111", RecoveryDecisionType.VERIFY_SUCCESS
        );

        assertEquals(1, results.size());
        ParticipantRecoveryResult res = results.get(0);
        assertFalse(res.success());
        assertEquals(400, res.httpStatusCode());
        assertTrue(res.message().contains("does not support"));

        // Verify no HTTP request was attempted
        verify(restClient, never()).post();
    }

    @Test
    @DisplayName("Participant without recoveryActionPath is safely skipped")
    void dispatchRecovery_noActionPath_skipped() {
        ParticipantConfigEntity config = new ParticipantConfigEntity(
                "shop_app",
                "read_only_reporter",
                "https://api.reporter.com",
                "/status",
                null,
                "CONFIRM,CANCEL",
                0.8,
                3000
        );

        when(repository.findByAppId("shop_app")).thenReturn(List.of(config));

        List<ParticipantRecoveryResult> results = dispatcher.dispatchRecovery(
                "shop_app", "tx-222", RecoveryDecisionType.VERIFY_SUCCESS
        );

        assertEquals(1, results.size());
        ParticipantRecoveryResult res = results.get(0);
        assertTrue(res.success());
        assertEquals(204, res.httpStatusCode());
        assertTrue(res.message().contains("Skipped"));

        verify(restClient, never()).post();
    }

    @Test
    @DisplayName("WAIT and MANUAL_ESCALATION decisions skip participant dispatch")
    void dispatchRecovery_waitAndEscalate_skipsDispatch() {
        List<ParticipantRecoveryResult> waitResults = dispatcher.dispatchRecovery(
                "shop_app", "tx-333", RecoveryDecisionType.WAIT
        );
        assertTrue(waitResults.isEmpty());

        List<ParticipantRecoveryResult> escalateResults = dispatcher.dispatchRecovery(
                "shop_app", "tx-333", RecoveryDecisionType.MANUAL_ESCALATION
        );
        assertTrue(escalateResults.isEmpty());

        verify(repository, never()).findByAppId(anyString());
    }

    @Test
    @DisplayName("Network error is captured as failure result without throwing")
    void dispatchRecovery_networkError_capturedAsFailure() {
        ParticipantConfigEntity config = new ParticipantConfigEntity(
                "shop_app",
                "flaky_service",
                "https://api.flaky.com",
                "/status",
                "/recovery",
                "CONFIRM",
                0.8,
                1000
        );

        when(repository.findByAppId("shop_app")).thenReturn(List.of(config));
        when(restClient.post()).thenThrow(new RuntimeException("Connection timed out"));

        List<ParticipantRecoveryResult> results = dispatcher.dispatchRecovery(
                "shop_app", "tx-444", RecoveryDecisionType.VERIFY_SUCCESS
        );

        assertEquals(1, results.size());
        ParticipantRecoveryResult res = results.get(0);
        assertFalse(res.success());
        assertEquals(500, res.httpStatusCode());
        assertTrue(res.message().contains("Connection timed out"));
    }

    @Test
    @DisplayName("Dispatcher executes correctly without ThreadLocal TenantContext (worker decoupling)")
    void dispatchRecovery_worksWithoutTenantContext() {
        assertNull(TenantContext.getCurrentTenant());

        ParticipantConfigEntity config = new ParticipantConfigEntity(
                "background_tenant",
                "worker_part",
                "https://api.worker.com",
                "/status",
                "/action",
                "CONFIRM",
                0.9,
                3000
        );

        when(repository.findByAppId("background_tenant")).thenReturn(List.of(config));

        List<ParticipantRecoveryResult> results = dispatcher.dispatchRecovery(
                "background_tenant", "tx-555", RecoveryDecisionType.VERIFY_SUCCESS
        );

        assertEquals(1, results.size());
        assertTrue(results.get(0).success());
        assertNull(TenantContext.getCurrentTenant()); // Context remained unpolluted
    }
}
