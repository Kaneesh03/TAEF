package com.taef.server.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Objects;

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

    public AdminSecurityGuard(
            @Value("${taef.admin.master-key:}") String configuredMasterKey) {
        String envKey = System.getenv("TAEF_ADMIN_MASTER_KEY");
        if (configuredMasterKey != null && !configuredMasterKey.isBlank()) {
            this.masterKey = configuredMasterKey.trim();
        } else if (envKey != null && !envKey.isBlank()) {
            this.masterKey = envKey.trim();
        } else {
            // Development fallback with prominent warning
            this.masterKey = "taef_master_admin_dev_secret_key_change_me_in_prod";
            log.warn("No TAEF_ADMIN_MASTER_KEY configured! Using development fallback key. " +
                    "Set 'taef.admin.master-key' or 'TAEF_ADMIN_MASTER_KEY' environment variable for production.");
        }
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
