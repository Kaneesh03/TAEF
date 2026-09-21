package com.taef.server.config;

import com.taef.core.engine.RecoveryOrchestrator;
import com.taef.core.engine.StandardRecoveryOrchestrator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring configuration providing beans for the TAEF Recovery Execution Engine.
 */
@Configuration
public class RecoveryExecutionConfig {

    @Bean
    public RecoveryOrchestrator recoveryOrchestrator() {
        return new StandardRecoveryOrchestrator();
    }
}
