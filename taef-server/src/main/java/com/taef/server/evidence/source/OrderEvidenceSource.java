package com.taef.server.evidence.source;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class OrderEvidenceSource extends AbstractHttpEvidenceSource {

    public static final String SOURCE_ID = "ORDER";
    public static final double DEFAULT_RELIABILITY = 0.90;

    @Autowired
    public OrderEvidenceSource(
            @Value("${taef.simulator.order-url:http://localhost:8082}") String baseUrl,
            RestClient.Builder restClientBuilder) {
        super(SOURCE_ID, "order", baseUrl, DEFAULT_RELIABILITY,
                (restClientBuilder != null ? restClientBuilder : RestClient.builder()).build());
    }

    public OrderEvidenceSource(String baseUrl, RestClient restClient, double initialReliability) {
        super(SOURCE_ID, "order", baseUrl, initialReliability, restClient);
    }
}
