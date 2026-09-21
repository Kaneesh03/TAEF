package com.taef.server.config;

import com.taef.core.engine.RecoveryDecisionConfig;
import com.taef.core.engine.RecoveryDecisionEngine;
import com.taef.core.engine.ThresholdRecoveryDecisionEngine;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring configuration providing beans for the TAEF Recovery Decision Engine.
 */
@Configuration
public class RecoveryDecisionEngineConfig {

    @Bean
    public RecoveryDecisionConfig recoveryDecisionConfig() {
        return RecoveryDecisionConfig.DEFAULT;
    }

    @Bean
    public RecoveryDecisionEngine recoveryDecisionEngine(RecoveryDecisionConfig config) {
        return new ThresholdRecoveryDecisionEngine(config);
    }
}
