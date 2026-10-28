package com.taef.client;

import com.taef.core.model.TransactionState;
import com.taef.server.api.v1.dto.CreateTransactionV1Request;
import com.taef.server.api.v1.dto.CreateTransactionV1Response;
import com.taef.server.api.v1.dto.ParticipantConfigV1Response;
import com.taef.server.api.v1.dto.RegisterParticipantV1Request;
import com.taef.server.api.v1.dto.ReportAmbiguousV1Request;
import com.taef.server.api.v1.dto.ReportAmbiguousV1Response;
import com.taef.server.api.v1.dto.TransactionStatusV1Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaefMiddlewareClientTest {

    private RestClient mockRestClient;
    private RestClient.RequestBodyUriSpec mockRequestPost;
    private RestClient.RequestHeadersUriSpec mockRequestGet;
    private RestClient.RequestHeadersUriSpec mockRequestDelete;
    private RestClient.ResponseSpec mockResponseSpec;

    private TaefMiddlewareClient client;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        mockRestClient = mock(RestClient.class);
        mockRequestPost = mock(RestClient.RequestBodyUriSpec.class);
        mockRequestGet = mock(RestClient.RequestHeadersUriSpec.class);
        mockRequestDelete = mock(RestClient.RequestHeadersUriSpec.class);
        mockResponseSpec = mock(RestClient.ResponseSpec.class);

        when(mockRestClient.post()).thenReturn(mockRequestPost);
        when(mockRestClient.get()).thenReturn(mockRequestGet);
        when(mockRestClient.delete()).thenReturn(mockRequestDelete);

        when(mockRequestPost.uri(anyString())).thenReturn(mockRequestPost);
        when(mockRequestPost.uri(anyString(), any(Object[].class))).thenReturn(mockRequestPost);
        when(mockRequestPost.body(any(Object.class))).thenReturn(mockRequestPost);
        when(mockRequestPost.retrieve()).thenReturn(mockResponseSpec);

        when(mockRequestGet.uri(anyString())).thenReturn(mockRequestGet);
        when(mockRequestGet.uri(anyString(), any(Object[].class))).thenReturn(mockRequestGet);
        when(mockRequestGet.retrieve()).thenReturn(mockResponseSpec);

        when(mockRequestDelete.uri(anyString(), any(Object[].class))).thenReturn(mockRequestDelete);
        when(mockRequestDelete.retrieve()).thenReturn(mockResponseSpec);

        client = new TaefMiddlewareClient("https://taef-middleware.local", "taef_live_test_key_123", mockRestClient);
    }

    @Test
    @DisplayName("registerTransaction invokes /api/v1/transactions with request body")
    void registerTransaction_sendsCorrectRequest() {
        CreateTransactionV1Response mockResp = new CreateTransactionV1Response(
                "tx-12345", "ORD-999", TransactionState.RUNNING, Instant.now()
        );
        when(mockResponseSpec.body(eq(CreateTransactionV1Response.class))).thenReturn(mockResp);

        CreateTransactionV1Response response = client.registerTransaction(
                "ORD-999", List.of("stock:P1"), List.of("payment", "inventory")
        );

        assertNotNull(response);
        assertEquals("tx-12345", response.transactionId());
        assertEquals(TransactionState.RUNNING, response.status());

        verify(mockRequestPost).uri("/api/v1/transactions");
        verify(mockRequestPost).body(any(CreateTransactionV1Request.class));
    }

    @Test
    @DisplayName("reportAmbiguous invokes /api/v1/transactions/{id}/ambiguous")
    void reportAmbiguous_sendsCorrectRequest() {
        ReportAmbiguousV1Response mockResp = new ReportAmbiguousV1Response(
                "tx-12345", TransactionState.IN_DOUBT, true, "504 Gateway Timeout"
        );
        when(mockResponseSpec.body(eq(ReportAmbiguousV1Response.class))).thenReturn(mockResp);

        ReportAmbiguousV1Response response = client.reportAmbiguous(
                "tx-12345", "504 Gateway Timeout", "payment"
        );

        assertNotNull(response);
        assertEquals(TransactionState.IN_DOUBT, response.status());
        assertTrue(response.recoveryScheduled());

        verify(mockRequestPost).uri(eq("/api/v1/transactions/{id}/ambiguous"), eq("tx-12345"));
        verify(mockRequestPost).body(any(ReportAmbiguousV1Request.class));
    }

    @Test
    @DisplayName("getTransactionStatus invokes GET /api/v1/transactions/{id}")
    void getTransactionStatus_sendsGet() {
        TransactionStatusV1Response mockResp = new TransactionStatusV1Response(
                "tx-12345", "ORD-999", "test-app", TransactionState.IN_DOUBT, 1, Instant.now(), Instant.now(), null
        );
        when(mockResponseSpec.body(eq(TransactionStatusV1Response.class))).thenReturn(mockResp);

        TransactionStatusV1Response response = client.getTransactionStatus("tx-12345");

        assertNotNull(response);
        assertEquals("tx-12345", response.transactionId());
        assertEquals(TransactionState.IN_DOUBT, response.status());

        verify(mockRequestGet).uri(eq("/api/v1/transactions/{id}"), eq("tx-12345"));
    }

    @Test
    @DisplayName("triggerRecovery invokes POST /api/v1/transactions/{id}/recovery/trigger")
    void triggerRecovery_sendsPost() {
        when(mockResponseSpec.body(any(ParameterizedTypeReference.class))).thenReturn(Map.of("success", true));

        Map<String, Object> result = client.triggerRecovery("tx-12345");

        assertNotNull(result);
        assertEquals(true, result.get("success"));

        verify(mockRequestPost).uri(eq("/api/v1/transactions/{id}/recovery/trigger"), eq("tx-12345"));
    }

    @Test
    @DisplayName("getAuditTimeline invokes GET /api/v1/transactions/{id}/audit")
    void getAuditTimeline_sendsGet() {
        when(mockResponseSpec.body(any(ParameterizedTypeReference.class))).thenReturn(Map.of("transactionId", "tx-12345"));

        Map<String, Object> result = client.getAuditTimeline("tx-12345");

        assertNotNull(result);
        assertEquals("tx-12345", result.get("transactionId"));

        verify(mockRequestGet).uri(eq("/api/v1/transactions/{id}/audit"), eq("tx-12345"));
    }

    @Test
    @DisplayName("registerParticipant invokes POST /api/v1/participants")
    void registerParticipant_sendsPost() {
        ParticipantConfigV1Response mockResp = new ParticipantConfigV1Response(
                "payment", "https://api.payment.com", "/status", "/cancel",
                Set.of("CONFIRM", "CANCEL"), 0.9, 3000, Instant.now()
        );
        when(mockResponseSpec.body(eq(ParticipantConfigV1Response.class))).thenReturn(mockResp);

        RegisterParticipantV1Request request = new RegisterParticipantV1Request(
                "payment", "https://api.payment.com", "/status", "/cancel", "CONFIRM,CANCEL", 0.9, 3000
        );

        ParticipantConfigV1Response response = client.registerParticipant(request);

        assertNotNull(response);
        assertEquals("payment", response.participantId());

        verify(mockRequestPost).uri("/api/v1/participants");
    }

    @Test
    @DisplayName("listParticipants invokes GET /api/v1/participants")
    void listParticipants_sendsGet() {
        ParticipantConfigV1Response p1 = new ParticipantConfigV1Response(
                "p1", "https://api.p1.com", "/status", null, Set.of("CONFIRM"), 0.8, 2000, Instant.now()
        );
        when(mockResponseSpec.body(any(ParameterizedTypeReference.class))).thenReturn(List.of(p1));

        List<ParticipantConfigV1Response> list = client.listParticipants();

        assertEquals(1, list.size());
        assertEquals("p1", list.get(0).participantId());

        verify(mockRequestGet).uri("/api/v1/participants");
    }

    @Test
    @DisplayName("deleteParticipant invokes DELETE /api/v1/participants/{id}")
    void deleteParticipant_sendsDelete() {
        client.deleteParticipant("p1");
        verify(mockRequestDelete).uri(eq("/api/v1/participants/{participantId}"), eq("p1"));
    }

    @Test
    @DisplayName("RestClientResponseException is wrapped into TaefClientException")
    void errorHandling_wrapsProperly() {
        RestClientResponseException mockEx = mock(RestClientResponseException.class);
        when(mockEx.getStatusCode()).thenReturn(org.springframework.http.HttpStatus.NOT_FOUND);
        when(mockEx.getStatusText()).thenReturn("Not Found");
        when(mockEx.getResponseBodyAsString()).thenReturn("{\"error\":\"Transaction not found\"}");

        when(mockRequestGet.retrieve()).thenThrow(mockEx);

        TaefClientException ex = assertThrows(TaefClientException.class, () -> client.getTransactionStatus("tx-999"));
        assertEquals(404, ex.getStatusCode());
        assertTrue(ex.getMessage().contains("Not Found"));
    }
}
