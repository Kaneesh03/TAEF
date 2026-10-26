package com.taef.server.controller;

import com.taef.server.security.AdminSecurityGuard;
import com.taef.server.security.ApiKeyRepository;
import com.taef.server.security.AppEntity;
import com.taef.server.security.AppProvisioningService;
import com.taef.server.security.AppRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

class AdminAppControllerTest {

    private StubAppProvisioningService provisioningService;
    private AppRepository appRepository;
    private AdminSecurityGuard adminSecurityGuard;
    private AdminAppController controller;

    private static final String MASTER_KEY = "test_admin_master_secret";
    private static final String VALID_AUTH_HEADER = "Bearer " + MASTER_KEY;
    private static final String INVALID_AUTH_HEADER = "Bearer wrong_secret";

    static class StubAppProvisioningService extends AppProvisioningService {
        ProvisioningResult stubProvisionResult;
        RotateKeyResult stubRotateResult;
        String lastRevokedAppId;
        Long lastRevokedKeyId;
        boolean lastRevokeAllCalled = false;

        public StubAppProvisioningService() {
            super(Mockito.mock(AppRepository.class), Mockito.mock(ApiKeyRepository.class));
        }

        @Override
        public ProvisioningResult provisionApp(String name, String ownerEmail) {
            return stubProvisionResult;
        }

        @Override
        public RotateKeyResult rotateKey(String appId, Duration gracePeriod) {
            return stubRotateResult;
        }

        @Override
        public void revokeKey(String appId, Long keyId) {
            this.lastRevokedAppId = appId;
            this.lastRevokedKeyId = keyId;
        }

        @Override
        public void revokeAllKeys(String appId) {
            this.lastRevokedAppId = appId;
            this.lastRevokeAllCalled = true;
        }
    }

    @BeforeEach
    void setUp() {
        provisioningService = new StubAppProvisioningService();
        appRepository = Mockito.mock(AppRepository.class);
        adminSecurityGuard = new AdminSecurityGuard(MASTER_KEY);

        controller = new AdminAppController(provisioningService, appRepository, adminSecurityGuard);
    }

    @Test
    @DisplayName("Provision app without valid admin master key yields 403 Forbidden")
    void provisionApp_unauthorized_yields403() {
        ResponseEntity<?> response = controller.provisionApp(
                INVALID_AUTH_HEADER,
                new AdminAppController.ProvisionAppRequest("Store", "admin@store.com")
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("Provision app with valid master key creates app and returns 201 Created")
    void provisionApp_authorized_yields201() {
        AppProvisioningService.ProvisioningResult result =
                new AppProvisioningService.ProvisioningResult("app_001", "Store", "admin@store.com", "taef_live_key123", Instant.now());
        provisioningService.stubProvisionResult = result;

        ResponseEntity<?> response = controller.provisionApp(
                VALID_AUTH_HEADER,
                new AdminAppController.ProvisionAppRequest("Store", "admin@store.com")
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isEqualTo(result);
    }

    @Test
    @DisplayName("Provision app with blank fields returns 400 Bad Request")
    void provisionApp_blankFields_yields400() {
        ResponseEntity<?> response1 = controller.provisionApp(
                VALID_AUTH_HEADER,
                new AdminAppController.ProvisionAppRequest("", "admin@store.com")
        );
        assertThat(response1.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<?> response2 = controller.provisionApp(
                VALID_AUTH_HEADER,
                new AdminAppController.ProvisionAppRequest("Store", "")
        );
        assertThat(response2.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("Rotate key with valid master key returns 200 OK")
    void rotateKey_authorized_yields200() {
        AppProvisioningService.RotateKeyResult result =
                new AppProvisioningService.RotateKeyResult("app_001", "taef_live_rotated", Instant.now(), null);
        provisioningService.stubRotateResult = result;

        ResponseEntity<?> response = controller.rotateKey(
                VALID_AUTH_HEADER,
                "app_001",
                new AdminAppController.RotateKeyRequest(3600L)
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(result);
    }

    @Test
    @DisplayName("Revoke key with valid master key returns 200 OK")
    void revokeKey_authorized_yields200() {
        ResponseEntity<?> response = controller.revokeKeys(
                VALID_AUTH_HEADER,
                "app_001",
                new AdminAppController.RevokeKeyRequest(99L)
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(Map.of("status", "REVOKED", "appId", "app_001"));
        assertThat(provisioningService.lastRevokedAppId).isEqualTo("app_001");
        assertThat(provisioningService.lastRevokedKeyId).isEqualTo(99L);
    }

    @Test
    @DisplayName("List apps with valid master key returns list of registered apps")
    void listApps_authorized_yields200() {
        AppEntity app1 = new AppEntity("app_1", "App One", "one@test.com", Instant.now());
        when(appRepository.findAll()).thenReturn(List.of(app1));

        ResponseEntity<?> response = controller.listApps(VALID_AUTH_HEADER);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(List.of(app1));
    }
}
