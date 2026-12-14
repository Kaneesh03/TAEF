package com.taef.simulator.config;

import org.apache.catalina.connector.Connector;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

/**
 * Exposes all three simulator services on separate ports within a single
 * Spring Boot (Tomcat) process:
 *
 * <ul>
 *   <li>Port 8081 — PaymentServiceSim  (primary port, set via application.yml)</li>
 *   <li>Port 8084 — OrderServiceSim    (additional connector, free 8082 for TAEF Dashboard)</li>
 *   <li>Port 8083 — InventoryServiceSim (additional connector)</li>
 * </ul>
 *
 * <p>All three {@link org.springframework.web.bind.annotation.RestController}s are
 * deployed in the same servlet context, routed by their distinct path prefixes
 * ({@code /payment}, {@code /order}, {@code /inventory}).  A client connecting on
 * any of the three ports can therefore reach any controller.  This mirrors the
 * "different ports per service" contract specified in the Phase 0 requirements.
 */
@Configuration
public class MultiPortConfig {

    @Bean
    @ConditionalOnProperty(name = "taef.simulator.extra-ports", matchIfMissing = true)
    public WebServerFactoryCustomizer<TomcatServletWebServerFactory> additionalConnectors() {
        return factory -> {
            factory.addAdditionalTomcatConnectors(createConnector(8084));
            factory.addAdditionalTomcatConnectors(createConnector(8083));
        };
    }

    private Connector createConnector(int port) {
        Connector connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
        connector.setPort(port);
        return connector;
    }
}
