package com.taef.server.evidence.source;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class InventoryEvidenceSource extends AbstractHttpEvidenceSource {

    public static final String SOURCE_ID = "INVENTORY";
    public static final double DEFAULT_RELIABILITY = 0.85;

    @Autowired
    public InventoryEvidenceSource(
            @Value("${taef.simulator.inventory-url:http://localhost:8083}") String baseUrl,
            RestClient.Builder restClientBuilder) {
        super(SOURCE_ID, "inventory", baseUrl, DEFAULT_RELIABILITY,
                (restClientBuilder != null ? restClientBuilder : RestClient.builder()).build());
    }

    public InventoryEvidenceSource(String baseUrl, RestClient restClient, double initialReliability) {
        super(SOURCE_ID, "inventory", baseUrl, initialReliability, restClient);
    }
}
