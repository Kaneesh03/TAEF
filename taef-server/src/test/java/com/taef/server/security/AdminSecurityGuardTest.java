package com.taef.server.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdminSecurityGuardTest {

    @Test
    @DisplayName("Valid master Bearer token is authorized")
    void validMasterKey_isAuthorized() {
        AdminSecurityGuard guard = new AdminSecurityGuard("test_secret_master_key_123");
        assertThat(guard.isAuthorized("Bearer test_secret_master_key_123")).isTrue();
    }

    @Test
    @DisplayName("Invalid master key is rejected")
    void invalidMasterKey_isRejected() {
        AdminSecurityGuard guard = new AdminSecurityGuard("test_secret_master_key_123");
        assertThat(guard.isAuthorized("Bearer wrong_master_key")).isFalse();
    }

    @Test
    @DisplayName("Missing or malformed Authorization header is rejected")
    void missingOrMalformedHeader_isRejected() {
        AdminSecurityGuard guard = new AdminSecurityGuard("test_secret_master_key_123");
        assertThat(guard.isAuthorized(null)).isFalse();
        assertThat(guard.isAuthorized("")).isFalse();
        assertThat(guard.isAuthorized("Basic dXNlcjpwYXNz")).isFalse();
        assertThat(guard.isAuthorized("Bearer ")).isFalse();
    }

    @Test
    @DisplayName("Resolves master key from configured property")
    void resolvesMasterKey_fromProperty() {
        AdminSecurityGuard guard = new AdminSecurityGuard("prop_secret_key_456", null, false);
        assertThat(guard.getMasterKey()).isEqualTo("prop_secret_key_456");
        assertThat(guard.isAuthorized("Bearer prop_secret_key_456")).isTrue();
    }

    @Test
    @DisplayName("Resolves master key from env variable when property is null or blank")
    void resolvesMasterKey_fromEnvWhenPropertyBlank() {
        AdminSecurityGuard guard = new AdminSecurityGuard("", "env_secret_key_789", false);
        assertThat(guard.getMasterKey()).isEqualTo("env_secret_key_789");
        assertThat(guard.isAuthorized("Bearer env_secret_key_789")).isTrue();
    }

    @Test
    @DisplayName("Property master key takes precedence over env variable")
    void propertyKey_takesPrecedenceOverEnv() {
        AdminSecurityGuard guard = new AdminSecurityGuard("prop_key", "env_key", false);
        assertThat(guard.getMasterKey()).isEqualTo("prop_key");
        assertThat(guard.isAuthorized("Bearer prop_key")).isTrue();
        assertThat(guard.isAuthorized("Bearer env_key")).isFalse();
    }

    @Test
    @DisplayName("Blank key + no dev profile throws IllegalStateException with expected message")
    void blankKeyAndNoDevProfile_throwsIllegalStateException() {
        assertThatThrownBy(() -> new AdminSecurityGuard("", "", false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("TAEF_ADMIN_MASTER_KEY must be set");

        assertThatThrownBy(() -> new AdminSecurityGuard(null, null, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("TAEF_ADMIN_MASTER_KEY must be set");
    }

    @Test
    @DisplayName("Dev profile active with blank key generates random 32-byte key and succeeds")
    void devProfileActive_generatesRandomKeyAndWorks() {
        AdminSecurityGuard guard = new AdminSecurityGuard("", "", true);
        assertThat(guard.getMasterKey()).isNotBlank();
        // 32 bytes Base64 URL-safe without padding is 43 characters
        assertThat(guard.getMasterKey().length()).isGreaterThanOrEqualTo(40);
        assertThat(guard.isAuthorized("Bearer " + guard.getMasterKey())).isTrue();
    }
}
