package com.taef.server.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SSRFProtectionEngineTest {

    private final SSRFProtectionEngine defaultEngine = new SSRFProtectionEngine(false, false);
    private final SSRFProtectionEngine loopbackAllowedEngine = new SSRFProtectionEngine(true, false);
    private final SSRFProtectionEngine httpsRequiredEngine = new SSRFProtectionEngine(false, true);

    @Test
    @DisplayName("Valid public IP URL passes SSRF validation")
    void validateUrl_validPublicIp_passes() {
        assertDoesNotThrow(() -> defaultEngine.validateUrl("https://93.184.216.34/v1/orders/123/status"));
        assertTrue(defaultEngine.isSafe("https://93.184.216.34/v1/orders/123/status"));
    }

    @Test
    @DisplayName("AWS/GCP/Azure IMDS link-local metadata IP 169.254.169.254 is blocked")
    void validateUrl_cloudMetadataIp_isBlocked() {
        SsrfProtectionException ex = assertThrows(SsrfProtectionException.class,
                () -> defaultEngine.validateUrl("http://169.254.169.254/latest/meta-data"));
        assertTrue(ex.getMessage().contains("forbidden"));
        assertFalse(defaultEngine.isSafe("http://169.254.169.254/latest/meta-data"));
    }

    @Test
    @DisplayName("GCP metadata hostname metadata.google.internal is blocked")
    void validateUrl_cloudMetadataHostname_isBlocked() {
        assertThrows(SsrfProtectionException.class,
                () -> defaultEngine.validateUrl("http://metadata.google.internal/computeMetadata/v1/"));
    }

    @Test
    @DisplayName("RFC 1918 Class A private IP (10.0.0.1) is blocked")
    void validateUrl_rfc1918ClassA_isBlocked() {
        SsrfProtectionException ex = assertThrows(SsrfProtectionException.class,
                () -> defaultEngine.validateUrl("http://10.0.0.1:8080/status"));
        assertTrue(ex.getMessage().contains("private internal network"));
    }

    @Test
    @DisplayName("RFC 1918 Class B private IP (172.16.0.1) is blocked")
    void validateUrl_rfc1918ClassB_isBlocked() {
        SsrfProtectionException ex = assertThrows(SsrfProtectionException.class,
                () -> defaultEngine.validateUrl("http://172.16.0.1:8080/status"));
        assertTrue(ex.getMessage().contains("private internal network"));
    }

    @Test
    @DisplayName("RFC 1918 Class C private IP (192.168.1.1) is blocked")
    void validateUrl_rfc1918ClassC_isBlocked() {
        SsrfProtectionException ex = assertThrows(SsrfProtectionException.class,
                () -> defaultEngine.validateUrl("http://192.168.1.1:8080/status"));
        assertTrue(ex.getMessage().contains("private internal network"));
    }

    @Test
    @DisplayName("Loopback IP 127.0.0.1 is blocked by default but allowed when configured")
    void validateUrl_loopbackAddress_blockedByDefaultAllowedWhenConfigured() {
        // Blocked by default
        assertThrows(SsrfProtectionException.class,
                () -> defaultEngine.validateUrl("http://127.0.0.1:8080/status"));

        // Allowed when allowLoopback is true
        assertDoesNotThrow(() -> loopbackAllowedEngine.validateUrl("http://127.0.0.1:8080/status"));
    }

    @Test
    @DisplayName("IPv6 loopback [::1] is blocked by default")
    void validateUrl_ipv6Loopback_blockedByDefault() {
        assertThrows(SsrfProtectionException.class,
                () -> defaultEngine.validateUrl("http://[::1]:8080/status"));
    }

    @Test
    @DisplayName("Unsupported protocol schemes (file, ftp) are rejected")
    void validateUrl_unsupportedSchemes_rejected() {
        assertThrows(SsrfProtectionException.class, () -> defaultEngine.validateUrl("file:///etc/passwd"));
        assertThrows(SsrfProtectionException.class, () -> defaultEngine.validateUrl("ftp://files.internal/doc"));
    }

    @Test
    @DisplayName("HTTPS requirement blocks plain HTTP URLs when requireHttps is enabled")
    void validateUrl_requireHttps_blocksHttp() {
        assertThrows(SsrfProtectionException.class,
                () -> httpsRequiredEngine.validateUrl("http://93.184.216.34/status"));

        assertDoesNotThrow(() -> httpsRequiredEngine.validateUrl("https://93.184.216.34/status"));
    }

    @Test
    @DisplayName("Null and blank URLs are rejected")
    void validateUrl_nullOrBlank_rejected() {
        assertThrows(SsrfProtectionException.class, () -> defaultEngine.validateUrl(null));
        assertThrows(SsrfProtectionException.class, () -> defaultEngine.validateUrl("   "));
    }
}
