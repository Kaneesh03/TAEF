package com.taef.server.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;

/**
 * Service managing application tenant provisioning, cryptographic API key generation,
 * key rotation with optional grace periods, and key revocation.
 *
 * <p>Security guarantee: Raw API keys are returned exactly once upon creation/rotation.
 * Only the SHA-256 hash is persisted in the database.
 */
@Service
public class AppProvisioningService {

    private static final Logger log = LoggerFactory.getLogger(AppProvisioningService.class);
    private static final String KEY_PREFIX = "taef_live_";
    private static final int RANDOM_BYTES_COUNT = 20; // 40 hex characters

    private final AppRepository appRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final SecureRandom secureRandom = new SecureRandom();

    public AppProvisioningService(AppRepository appRepository, ApiKeyRepository apiKeyRepository) {
        this.appRepository = Objects.requireNonNull(appRepository, "appRepository must not be null");
        this.apiKeyRepository = Objects.requireNonNull(apiKeyRepository, "apiKeyRepository must not be null");
    }

    @Transactional
    public ProvisioningResult provisionApp(String name, String ownerEmail) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be null or blank");
        }
        if (ownerEmail == null || ownerEmail.isBlank()) {
            throw new IllegalArgumentException("ownerEmail must not be null or blank");
        }

        String appId = "app_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        Instant now = Instant.now();

        AppEntity app = new AppEntity(appId, name.trim(), ownerEmail.trim(), now);
        appRepository.save(app);

        String rawApiKey = generateRawKey();
        String keyHash = hashKey(rawApiKey);
        String prefix = rawApiKey.substring(0, Math.min(rawApiKey.length(), 14));

        ApiKeyEntity apiKeyEntity = new ApiKeyEntity(appId, keyHash, prefix, ApiKeyStatus.ACTIVE, now, null);
        apiKeyRepository.save(apiKeyEntity);

        log.info("Provisioned new application tenant: appId='{}', name='{}', keyPrefix='{}'", appId, name, prefix);

        return new ProvisioningResult(appId, name, ownerEmail, rawApiKey, now);
    }

    @Transactional
    public RotateKeyResult rotateKey(String appId, Duration gracePeriod) {
        if (appId == null || appId.isBlank()) {
            throw new IllegalArgumentException("appId must not be null or blank");
        }

        AppEntity app = appRepository.findById(appId.trim())
                .orElseThrow(() -> new NoSuchElementException("Application not found: " + appId));

        Instant now = Instant.now();
        List<ApiKeyEntity> activeKeys = apiKeyRepository.findByAppIdAndStatus(app.getAppId(), ApiKeyStatus.ACTIVE);

        if (gracePeriod != null && !gracePeriod.isNegative() && !gracePeriod.isZero()) {
            Instant expiry = now.plus(gracePeriod);
            for (ApiKeyEntity existingKey : activeKeys) {
                existingKey.setExpiresAt(expiry);
                apiKeyRepository.save(existingKey);
            }
            log.info("Scheduled grace-period expiration for {} active key(s) of appId='{}' at {}",
                    activeKeys.size(), appId, expiry);
        } else {
            for (ApiKeyEntity existingKey : activeKeys) {
                existingKey.setStatus(ApiKeyStatus.REVOKED);
                apiKeyRepository.save(existingKey);
            }
            log.info("Revoked {} existing key(s) immediately for appId='{}'", activeKeys.size(), appId);
        }

        String rawApiKey = generateRawKey();
        String keyHash = hashKey(rawApiKey);
        String prefix = rawApiKey.substring(0, Math.min(rawApiKey.length(), 14));

        ApiKeyEntity newKey = new ApiKeyEntity(app.getAppId(), keyHash, prefix, ApiKeyStatus.ACTIVE, now, null);
        apiKeyRepository.save(newKey);

        log.info("Rotated API key for appId='{}', new keyPrefix='{}'", appId, prefix);

        return new RotateKeyResult(app.getAppId(), rawApiKey, now, newKey.getExpiresAt());
    }

    @Transactional
    public void revokeKey(String appId, Long keyId) {
        ApiKeyEntity key = apiKeyRepository.findById(keyId)
                .orElseThrow(() -> new NoSuchElementException("API key not found: " + keyId));

        if (!key.getAppId().equals(appId)) {
            throw new NoSuchElementException("API key not found for application: " + appId);
        }

        key.setStatus(ApiKeyStatus.REVOKED);
        apiKeyRepository.save(key);
        log.info("Revoked keyId={} for appId='{}'", keyId, appId);
    }

    @Transactional
    public void revokeAllKeys(String appId) {
        List<ApiKeyEntity> keys = apiKeyRepository.findByAppIdAndStatus(appId, ApiKeyStatus.ACTIVE);
        for (ApiKeyEntity key : keys) {
            key.setStatus(ApiKeyStatus.REVOKED);
            apiKeyRepository.save(key);
        }
        log.info("Revoked all active keys ({}) for appId='{}'", keys.size(), appId);
    }

    public String generateRawKey() {
        byte[] bytes = new byte[RANDOM_BYTES_COUNT];
        secureRandom.nextBytes(bytes);
        return KEY_PREFIX + HexFormat.of().formatHex(bytes);
    }

    public static String hashKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new IllegalArgumentException("rawKey must not be null or blank");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] encodedhash = digest.digest(rawKey.trim().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(encodedhash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available in JVM", e);
        }
    }

    public record ProvisioningResult(
            String appId,
            String name,
            String ownerEmail,
            String rawApiKey,
            Instant createdAt
    ) {}

    public record RotateKeyResult(
            String appId,
            String rawApiKey,
            Instant createdAt,
            Instant expiresAt
    ) {}
}
