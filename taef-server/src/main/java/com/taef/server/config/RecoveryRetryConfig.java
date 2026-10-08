package com.taef.server.config;

import com.taef.core.engine.ExponentialBackoffRetryPolicy;
import com.taef.core.engine.RecoveryRetryPolicy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class RecoveryRetryConfig {

    @Bean
    public RecoveryRetryPolicy recoveryRetryPolicy(
            @Value("${taef.recovery.max-attempts:3}") int maxAttempts,
            @Value("${taef.recovery.initial-backoff:2s}") Duration initialBackoff,
            @Value("${taef.recovery.backoff-multiplier:2.0}") double backoffMultiplier,
            @Value("${taef.recovery.max-backoff:30s}") Duration maxBackoff) {
        return new ExponentialBackoffRetryPolicy(maxAttempts, initialBackoff, backoffMultiplier, maxBackoff);
    }
}
