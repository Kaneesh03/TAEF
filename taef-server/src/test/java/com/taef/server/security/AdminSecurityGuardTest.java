package com.taef.server.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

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
}
