package com.taef.server.config;

import com.taef.core.engine.ResourceManager;
import com.taef.core.engine.ResourceReconciler;
import com.taef.core.engine.StandardResourceReconciler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring configuration providing beans for the TAEF Resource Reconciliation Engine.
 */
@Configuration
public class ResourceReconciliationConfig {

    @Bean
    public ResourceReconciler resourceReconciler(ResourceManager resourceManager) {
        return new StandardResourceReconciler(resourceManager);
    }
}
