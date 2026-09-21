package com.taef.server.evidence;

import com.taef.core.model.Evidence;
import com.taef.core.model.ReportedState;
import com.taef.server.evidence.source.InventoryEvidenceSource;
import com.taef.server.evidence.source.OrderEvidenceSource;
import com.taef.server.evidence.source.PaymentEvidenceSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class SimulatorEvidenceSourceTest {

    @Test
    @DisplayName("10. PaymentEvidenceSource communicates with payment simulator and maps SUCCESS")
    void testPaymentEvidenceSourceSuccess() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo("http://localhost:8081/payment/TX-001/status"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":\"TX-001\",\"status\":\"SUCCESS\"}", MediaType.APPLICATION_JSON));

        PaymentEvidenceSource source = new PaymentEvidenceSource("http://localhost:8081", builder.build(), 0.95);

        Evidence evidence = source.query("TX-001");

        mockServer.verify();
        assertThat(evidence).isNotNull();
        assertThat(evidence.getSourceId()).isEqualTo("PAYMENT");
        assertThat(evidence.getTransactionId()).isEqualTo("TX-001");
        assertThat(evidence.getReportedState()).isEqualTo(ReportedState.SUCCESS);
        assertThat(evidence.getSourceReliabilityAtCapture()).isEqualTo(0.95);
        assertThat(evidence.getTimestamp()).isNotNull();
    }

    @Test
    @DisplayName("OrderEvidenceSource communicates with order simulator and maps FAILED")
    void testOrderEvidenceSourceFailed() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo("http://localhost:8082/order/TX-002/status"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":\"TX-002\",\"status\":\"FAILED\"}", MediaType.APPLICATION_JSON));

        OrderEvidenceSource source = new OrderEvidenceSource("http://localhost:8082", builder.build(), 0.90);

        Evidence evidence = source.query("TX-002");

        mockServer.verify();
        assertThat(evidence).isNotNull();
        assertThat(evidence.getSourceId()).isEqualTo("ORDER");
        assertThat(evidence.getTransactionId()).isEqualTo("TX-002");
        assertThat(evidence.getReportedState()).isEqualTo(ReportedState.FAILED);
        assertThat(evidence.getSourceReliabilityAtCapture()).isEqualTo(0.90);
    }

    @Test
    @DisplayName("InventoryEvidenceSource communicates with inventory simulator and maps TIMEOUT/UNKNOWN")
    void testInventoryEvidenceSourceTimeoutAndUnknown() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo("http://localhost:8083/inventory/TX-003/status"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":\"TX-003\",\"status\":\"TIMEOUT\"}", MediaType.APPLICATION_JSON));

        InventoryEvidenceSource source = new InventoryEvidenceSource("http://localhost:8083", builder.build(), 0.85);

        Evidence evidence = source.query("TX-003");

        mockServer.verify();
        assertThat(evidence).isNotNull();
        assertThat(evidence.getSourceId()).isEqualTo("INVENTORY");
        assertThat(evidence.getReportedState()).isEqualTo(ReportedState.UNKNOWN);
        assertThat(evidence.getSourceReliabilityAtCapture()).isEqualTo(0.85);
    }

    @Test
    @DisplayName("Communication failure throws EvidenceSourceException, distinguishing network failure from business state")
    void testCommunicationFailureThrowsEvidenceSourceException() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo("http://localhost:8081/payment/TX-004/status"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        PaymentEvidenceSource source = new PaymentEvidenceSource("http://localhost:8081", builder.build(), 0.95);

        assertThatThrownBy(() -> source.query("TX-004"))
                .isInstanceOf(EvidenceSourceException.class)
                .hasMessageContaining("Failed to query PAYMENT");

        mockServer.verify();
    }

    @Test
    @DisplayName("updateReliability adjusts reliability score bounded between 0.0 and 1.0")
    void testUpdateReliability() {
        PaymentEvidenceSource source = new PaymentEvidenceSource("http://localhost:8081", RestClient.builder().build(), 0.95);

        source.updateReliability(true);
        assertThat(source.getReliabilityScore()).isGreaterThan(0.95);

        source.updateReliability(false);
        source.updateReliability(false);
        assertThat(source.getReliabilityScore()).isLessThan(0.95);
    }
}
