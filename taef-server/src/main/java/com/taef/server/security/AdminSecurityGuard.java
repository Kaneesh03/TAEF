package com.taef.server.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Security guard enforcing master administrative credentials on {@code /api/v1/admin/**}.
 *
 * <p>Uses constant-time comparison ({@link MessageDigest#isEqual}) to prevent timing side-channel attacks.
 * Ordinary application tenant API keys cannot access administrative routes.
 */
@Component
public class AdminSecurityGuard {

    private static final Logger log = LoggerFactory.getLogger(AdminSecurityGuard.class);
    private static final String BEARER_PREFIX = "Bearer ";

    private final String masterKey;

    @Autowired
    public AdminSecurityGuard(
            @Value("${taef.admin.master-key:}") String configuredMasterKey,
            @Autowired(required = false) Environment environment) {
        this(configuredMasterKey, System.getenv("TAEF_ADMIN_MASTER_KEY"), isDevActive(environment));
    }

    /**
     * Test seam constructor allowing verification of resolution precedence, env vars, and dev profile behavior
     * without mutating system-wide environment variables.
     */
    public AdminSecurityGuard(String configuredMasterKey, String envKey, boolean devProfileActive) {
        if (configuredMasterKey != null && !configuredMasterKey.isBlank()) {
            this.masterKey = configuredMasterKey.trim();
        } else if (envKey != null && !envKey.isBlank()) {
            this.masterKey = envKey.trim();
        } else if (devProfileActive) {
            byte[] randomBytes = new byte[32];
            new SecureRandom().nextBytes(randomBytes);
            this.masterKey = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
            log.warn("No TAEF_ADMIN_MASTER_KEY configured. A random 32-byte dev master key was generated for the active 'dev' profile.");
        } else {
            throw new IllegalStateException("TAEF_ADMIN_MASTER_KEY must be set");
        }
    }

    public AdminSecurityGuard(String configuredMasterKey) {
        this(configuredMasterKey, null, false);
    }

    private static boolean isDevActive(Environment environment) {
        if (environment == null) {
            return false;
        }
        for (String profile : environment.getActiveProfiles()) {
            if ("dev".equalsIgnoreCase(profile)) {
                return true;
            }
        }
        return false;
    }

    public boolean isAuthorized(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith(BEARER_PREFIX)) {
            return false;
        }

        String providedKey = authorizationHeader.substring(BEARER_PREFIX.length()).trim();
        byte[] expected = masterKey.getBytes(StandardCharsets.UTF_8);
        byte[] actual = providedKey.getBytes(StandardCharsets.UTF_8);

        return MessageDigest.isEqual(expected, actual);
    }

    public String getMasterKey() {
        return masterKey;
    }
}
