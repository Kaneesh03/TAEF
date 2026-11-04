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
    @DisplayName("Tenant-isolated sourceId and no-op updateReliability")
    void sourceId_scopedToTenant_andUpdateReliabilityIsNoOp() {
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
        assertEquals("tenant_1:payment_gateway", source.getSourceId());
        assertEquals("payment_gateway", source.getParticipantId());
        assertEquals(0.90, source.getReliabilityScore(), 0.001);

        // updateReliability is a documented no-op; persisted reliability is managed by ReliabilityLearningService
        source.updateReliability(true);
        assertEquals(0.90, source.getReliabilityScore(), 0.001);
        source.updateReliability(false);
        assertEquals(0.90, source.getReliabilityScore(), 0.001);

        // Unscoped config falls back to participantId
        ParticipantConfigEntity unscopedConfig = new ParticipantConfigEntity(
                "",
                "standalone_service",
                "https://api.standalone.com",
                "/status",
                null,
                "CONFIRM",
                0.80,
                3000
        );
        DynamicParticipantEvidenceSource unscopedSource = new DynamicParticipantEvidenceSource(unscopedConfig);
        assertEquals("standalone_service", unscopedSource.getSourceId());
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
        assertEquals("tenant_1:inventory_service", evidence.getSourceId());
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
