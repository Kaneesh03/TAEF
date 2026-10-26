package com.taef.server.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AppProvisioningServiceTest {

    private AppRepository appRepository;
    private ApiKeyRepository apiKeyRepository;
    private AppProvisioningService service;

    @BeforeEach
    void setUp() {
        appRepository = Mockito.mock(AppRepository.class);
        apiKeyRepository = Mockito.mock(ApiKeyRepository.class);
        service = new AppProvisioningService(appRepository, apiKeyRepository);
    }

    @Test
    @DisplayName("Provisioning app creates AppEntity and active ApiKeyEntity with SHA-256 hash")
    void provisionApp_createsEntitiesAndReturnsRawKey() {
        when(appRepository.save(any(AppEntity.class))).thenAnswer(i -> i.getArgument(0));
        when(apiKeyRepository.save(any(ApiKeyEntity.class))).thenAnswer(i -> i.getArgument(0));

        AppProvisioningService.ProvisioningResult result =
                service.provisionApp("StoreFront", "owner@storefront.com");

        assertThat(result.appId()).startsWith("app_");
        assertThat(result.name()).isEqualTo("StoreFront");
        assertThat(result.ownerEmail()).isEqualTo("owner@storefront.com");
        assertThat(result.rawApiKey()).startsWith("taef_live_");

        ArgumentCaptor<ApiKeyEntity> keyCaptor = ArgumentCaptor.forClass(ApiKeyEntity.class);
        verify(apiKeyRepository).save(keyCaptor.capture());
        ApiKeyEntity savedKey = keyCaptor.getValue();

        assertThat(savedKey.getAppId()).isEqualTo(result.appId());
        assertThat(savedKey.getStatus()).isEqualTo(ApiKeyStatus.ACTIVE);
        assertThat(savedKey.getKeyPrefix()).isEqualTo(result.rawApiKey().substring(0, 14));
        assertThat(savedKey.getKeyHash()).isEqualTo(AppProvisioningService.hashKey(result.rawApiKey()));
    }

    @Test
    @DisplayName("Rotating key with immediate revocation revokes old keys and creates new active key")
    void rotateKey_immediateRevocation_marksOldRevoked() {
        String appId = "app_123";
        AppEntity app = new AppEntity(appId, "Test App", "owner@test.com", Instant.now());
        when(appRepository.findById(appId)).thenReturn(Optional.of(app));

        ApiKeyEntity oldKey = new ApiKeyEntity(appId, "hash1", "prefix1", ApiKeyStatus.ACTIVE, Instant.now().minusSeconds(100), null);
        when(apiKeyRepository.findByAppIdAndStatus(appId, ApiKeyStatus.ACTIVE)).thenReturn(List.of(oldKey));

        AppProvisioningService.RotateKeyResult result = service.rotateKey(appId, null);

        assertThat(oldKey.getStatus()).isEqualTo(ApiKeyStatus.REVOKED);
        assertThat(result.appId()).isEqualTo(appId);
        assertThat(result.rawApiKey()).startsWith("taef_live_");
    }

    @Test
    @DisplayName("Rotating key with grace period sets expiresAt on old keys")
    void rotateKey_gracePeriod_setsExpiresAtOnOldKeys() {
        String appId = "app_123";
        AppEntity app = new AppEntity(appId, "Test App", "owner@test.com", Instant.now());
        when(appRepository.findById(appId)).thenReturn(Optional.of(app));

        ApiKeyEntity oldKey = new ApiKeyEntity(appId, "hash1", "prefix1", ApiKeyStatus.ACTIVE, Instant.now().minusSeconds(100), null);
        when(apiKeyRepository.findByAppIdAndStatus(appId, ApiKeyStatus.ACTIVE)).thenReturn(List.of(oldKey));

        AppProvisioningService.RotateKeyResult result = service.rotateKey(appId, Duration.ofHours(24));

        assertThat(oldKey.getStatus()).isEqualTo(ApiKeyStatus.ACTIVE);
        assertThat(oldKey.getExpiresAt()).isNotNull();
        assertThat(oldKey.getExpiresAt()).isAfter(Instant.now());
        assertThat(result.appId()).isEqualTo(appId);
    }

    @Test
    @DisplayName("Revoking single key marks it REVOKED")
    void revokeKey_marksSingleKeyRevoked() {
        String appId = "app_123";
        ApiKeyEntity key = new ApiKeyEntity(appId, "hash1", "prefix1", ApiKeyStatus.ACTIVE, Instant.now(), null);
        key.setKeyId(42L);
        when(apiKeyRepository.findById(42L)).thenReturn(Optional.of(key));

        service.revokeKey(appId, 42L);

        assertThat(key.getStatus()).isEqualTo(ApiKeyStatus.REVOKED);
        verify(apiKeyRepository).save(key);
    }
}
