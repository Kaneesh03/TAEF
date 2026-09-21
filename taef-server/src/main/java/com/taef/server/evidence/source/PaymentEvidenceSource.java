package com.taef.server.evidence.source;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class PaymentEvidenceSource extends AbstractHttpEvidenceSource {

    public static final String SOURCE_ID = "PAYMENT";
    public static final double DEFAULT_RELIABILITY = 0.95;

    @Autowired
    public PaymentEvidenceSource(
            @Value("${taef.simulator.payment-url:http://localhost:8081}") String baseUrl,
            RestClient.Builder restClientBuilder) {
        super(SOURCE_ID, "payment", baseUrl, DEFAULT_RELIABILITY,
                (restClientBuilder != null ? restClientBuilder : RestClient.builder()).build());
    }

    public PaymentEvidenceSource(String baseUrl, RestClient restClient, double initialReliability) {
        super(SOURCE_ID, "payment", baseUrl, initialReliability, restClient);
    }
}
