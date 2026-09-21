package com.taef.server.config;

import com.taef.core.engine.FusionConfig;
import com.taef.core.engine.FusionEngine;
import com.taef.core.engine.TrustAdaptiveFusionEngine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FusionEngineConfig {

    @Bean
    public FusionConfig fusionConfig(
            @Value("${taef.fusion.lambda:0.01}") double lambda,
            @Value("${taef.fusion.beta:0.5}") double beta) {
        return new FusionConfig(lambda, beta);
    }

    @Bean
    public FusionEngine fusionEngine(FusionConfig fusionConfig) {
        return new TrustAdaptiveFusionEngine(fusionConfig);
    }
}
