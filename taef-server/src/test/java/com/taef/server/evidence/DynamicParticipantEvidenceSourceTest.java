package com.taef.server.evidence;

import com.taef.core.model.Evidence;
import com.taef.core.model.ReportedState;
import com.taef.server.evidence.source.DynamicParticipantEvidenceSource;
import com.taef.server.participant.ParticipantConfigEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DynamicParticipantEvidenceSourceTest {

    @Test
    @DisplayName("Reliability scores update and clamp correctly")
    void updateReliability_adjustsAndClamps() {
        ParticipantConfigEntity config = new ParticipantConfigEntity(
                "tenant_1",
                "payment_gateway",
                "https://api.gateway.com",
                "/orders/{transactionId}/status",
                null,
                "CONFIRM",
                0.90,
                3000
        );

        DynamicParticipantEvidenceSource source = new DynamicParticipantEvidenceSource(config);
        assertEquals("payment_gateway", source.getSourceId());
        assertEquals(0.90, source.getReliabilityScore(), 0.001);

        // Success increases by 0.02
        source.updateReliability(true);
        assertEquals(0.92, source.getReliabilityScore(), 0.001);

        // Multiple increases clamp to 1.0
        for (int i = 0; i < 10; i++) {
            source.updateReliability(true);
        }
        assertEquals(1.0, source.getReliabilityScore(), 0.001);

        // Failure decreases by 0.05
        source.updateReliability(false);
        assertEquals(0.95, source.getReliabilityScore(), 0.001);

        // Multiple decreases clamp to 0.0
        for (int i = 0; i < 25; i++) {
            source.updateReliability(false);
        }
        assertEquals(0.0, source.getReliabilityScore(), 0.001);
    }

    @Test
    @DisplayName("Status response maps correctly to ReportedState")
    @SuppressWarnings("unchecked")
    void query_successfulResponse_returnsMappedEvidence() {
        ParticipantConfigEntity config = new ParticipantConfigEntity(
                "tenant_1",
                "inventory_service",
                "https://api.inventory.com",
                "/stock/orders/{transactionId}/status",
                null,
                "CONFIRM,CANCEL",
                0.85,
                2000
        );

        RestClient mockRestClient = mock(RestClient.class);
        RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);

        when(mockRestClient.get()).thenReturn(uriSpec);
        when(uriSpec.uri(anyString())).thenReturn(uriSpec);
        when(uriSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.body(any(ParameterizedTypeReference.class))).thenReturn(Map.of("status", "CONFIRMED"));

        DynamicParticipantEvidenceSource source = new DynamicParticipantEvidenceSource(config, mockRestClient);
        Evidence evidence = source.query("tx-12345");

        assertNotNull(evidence);
        assertEquals("inventory_service", evidence.getSourceId());
        assertEquals("tx-12345", evidence.getTransactionId());
        assertEquals(ReportedState.SUCCESS, evidence.getReportedState());
        assertEquals(0.85, evidence.getSourceReliabilityAtCapture(), 0.001);
    }

    @Test
    @DisplayName("Communication failure wraps into EvidenceSourceException")
    void query_networkFailure_throwsEvidenceSourceException() {
        ParticipantConfigEntity config = new ParticipantConfigEntity(
                "tenant_1",
                "shipping_service",
                "https://api.shipping.com",
                "/status",
                null,
                "CANCEL",
                0.80,
                1000
        );

        RestClient mockRestClient = mock(RestClient.class);
        when(mockRestClient.get()).thenThrow(new RuntimeException("Connection timed out"));

        DynamicParticipantEvidenceSource source = new DynamicParticipantEvidenceSource(config, mockRestClient);

        EvidenceSourceException ex = assertThrows(EvidenceSourceException.class,
                () -> source.query("tx-999"));
        assertTrue(ex.getMessage().contains("shipping_service"));
    }
}
