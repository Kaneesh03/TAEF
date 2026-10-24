package com.taef.server.ecommerce;

import com.taef.core.model.Evidence;
import com.taef.core.model.ReportedState;
import com.taef.server.evidence.source.InventoryEvidenceSource;
import com.taef.server.evidence.source.OrderEvidenceSource;
import com.taef.server.evidence.source.PaymentEvidenceSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class EvidenceSourceCorrelationIT {

    @Test
    @DisplayName("PaymentEvidenceSource queries GET /payment/{id}/status and maps SUCCESS")
    void paymentEvidenceSource_queriesSuccessStatus() {
        String txId = UUID.randomUUID().toString();
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo("http://localhost:8081/payment/" + txId + "/status"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"status\":\"SUCCESS\"}", MediaType.APPLICATION_JSON));

        PaymentEvidenceSource source = new PaymentEvidenceSource("http://localhost:8081", builder.build(), 0.95);
        Evidence evidence = source.query(txId);

        mockServer.verify();
        assertThat(evidence.getSourceId()).isEqualTo("PAYMENT");
        assertThat(evidence.getTransactionId()).isEqualTo(txId);
        assertThat(evidence.getReportedState()).isEqualTo(ReportedState.SUCCESS);
    }

    @Test
    @DisplayName("PaymentEvidenceSource queries GET /payment/{id}/status and maps FAILED")
    void paymentEvidenceSource_queriesFailedStatus() {
        String txId = UUID.randomUUID().toString();
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo("http://localhost:8081/payment/" + txId + "/status"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"status\":\"FAILED\"}", MediaType.APPLICATION_JSON));

        PaymentEvidenceSource source = new PaymentEvidenceSource("http://localhost:8081", builder.build(), 0.95);
        Evidence evidence = source.query(txId);

        mockServer.verify();
        assertThat(evidence.getReportedState()).isEqualTo(ReportedState.FAILED);
    }

    @Test
    @DisplayName("InventoryEvidenceSource queries RELEASED status and maps to ReportedState.UNKNOWN")
    void inventoryEvidenceSource_queriesReleasedStatus_mapsToUnknown() {
        String txId = UUID.randomUUID().toString();
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo("http://localhost:8083/inventory/" + txId + "/status"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"status\":\"RELEASED\"}", MediaType.APPLICATION_JSON));

        InventoryEvidenceSource source = new InventoryEvidenceSource("http://localhost:8083", builder.build(), 0.90);
        Evidence evidence = source.query(txId);

        mockServer.verify();
        assertThat(evidence.getSourceId()).isEqualTo("INVENTORY");
        assertThat(evidence.getTransactionId()).isEqualTo(txId);
        // Documented invariant: RELEASED is mapped to ReportedState.UNKNOWN
        assertThat(evidence.getReportedState()).isEqualTo(ReportedState.UNKNOWN);
    }

    @Test
    @DisplayName("InventoryEvidenceSource queries SUCCESS status and maps to ReportedState.SUCCESS")
    void inventoryEvidenceSource_queriesSuccessStatus() {
        String txId = UUID.randomUUID().toString();
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo("http://localhost:8083/inventory/" + txId + "/status"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"status\":\"SUCCESS\"}", MediaType.APPLICATION_JSON));

        InventoryEvidenceSource source = new InventoryEvidenceSource("http://localhost:8083", builder.build(), 0.90);
        Evidence evidence = source.query(txId);

        mockServer.verify();
        assertThat(evidence.getReportedState()).isEqualTo(ReportedState.SUCCESS);
    }

    @Test
    @DisplayName("OrderEvidenceSource queries SUCCESS status and maps to ReportedState.SUCCESS")
    void orderEvidenceSource_queriesSuccessStatus() {
        String txId = UUID.randomUUID().toString();
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo("http://localhost:8082/order/" + txId + "/status"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"status\":\"SUCCESS\"}", MediaType.APPLICATION_JSON));

        OrderEvidenceSource source = new OrderEvidenceSource("http://localhost:8082", builder.build(), 0.90);
        Evidence evidence = source.query(txId);

        mockServer.verify();
        assertThat(evidence.getSourceId()).isEqualTo("ORDER");
        assertThat(evidence.getTransactionId()).isEqualTo(txId);
        assertThat(evidence.getReportedState()).isEqualTo(ReportedState.SUCCESS);
    }

    @Test
    @DisplayName("Evidence sources query UNKNOWN or unset status and map to ReportedState.UNKNOWN")
    void evidenceSource_queriesUnknownDefaultStatus() {
        String txId = UUID.randomUUID().toString();
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo("http://localhost:8081/payment/" + txId + "/status"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"status\":\"UNKNOWN\"}", MediaType.APPLICATION_JSON));

        PaymentEvidenceSource source = new PaymentEvidenceSource("http://localhost:8081", builder.build(), 0.95);
        Evidence evidence = source.query(txId);

        mockServer.verify();
        assertThat(evidence.getReportedState()).isEqualTo(ReportedState.UNKNOWN);
    }
}
