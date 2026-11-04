package com.taef.server.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BearerAuthenticationFilterTest {

    private ApiKeyRepository apiKeyRepository;
    private BearerAuthenticationFilter filter;
    private HttpServletRequest request;
    private HttpServletResponse response;
    private FilterChain filterChain;
    private StringWriter responseWriter;

    @BeforeEach
    void setUp() throws IOException {
        apiKeyRepository = Mockito.mock(ApiKeyRepository.class);
        filter = new BearerAuthenticationFilter(apiKeyRepository);
        request = Mockito.mock(HttpServletRequest.class);
        response = Mockito.mock(HttpServletResponse.class);
        filterChain = Mockito.mock(FilterChain.class);

        responseWriter = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(responseWriter));
        when(request.getRequestURI()).thenReturn("/api/v1/transactions");
        TenantContext.clear();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Missing Authorization header yields 401 Unauthorized")
    void missingAuthorizationHeader_yields401() throws ServletException, IOException {
        when(request.getHeader("Authorization")).thenReturn(null);

        filter.doFilterInternal(request, response, filterChain);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(filterChain, never()).doFilter(any(), any());
        assertThat(responseWriter.toString()).contains("Missing or invalid Bearer token");
        assertThat(TenantContext.isPresent()).isFalse();
    }

    @Test
    @DisplayName("Non-Bearer Authorization header yields 401 Unauthorized")
    void nonBearerHeader_yields401() throws ServletException, IOException {
        when(request.getHeader("Authorization")).thenReturn("Basic dXNlcjpwYXNz");

        filter.doFilterInternal(request, response, filterChain);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(filterChain, never()).doFilter(any(), any());
        assertThat(responseWriter.toString()).contains("Missing or invalid Bearer token");
    }

    @Test
    @DisplayName("Unknown API key hash yields 401 Unauthorized")
    void unknownApiKey_yields401() throws ServletException, IOException {
        when(request.getHeader("Authorization")).thenReturn("Bearer taef_live_unknownkey1234567890");
        when(apiKeyRepository.findByKeyHash(anyString())).thenReturn(Optional.empty());

        filter.doFilterInternal(request, response, filterChain);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(filterChain, never()).doFilter(any(), any());
        assertThat(responseWriter.toString()).contains("Invalid, revoked or expired API key");
        assertThat(TenantContext.isPresent()).isFalse();
    }

    @Test
    @DisplayName("Revoked API key yields 401 Unauthorized")
    void revokedApiKey_yields401() throws ServletException, IOException {
        String rawKey = "taef_live_revokedkey1234567890";
        String hash = AppProvisioningService.hashKey(rawKey);

        ApiKeyEntity revokedKey = new ApiKeyEntity("app_1", hash, "taef_live_revo", ApiKeyStatus.REVOKED, Instant.now(), null);
        when(request.getHeader("Authorization")).thenReturn("Bearer " + rawKey);
        when(apiKeyRepository.findByKeyHash(hash)).thenReturn(Optional.of(revokedKey));

        filter.doFilterInternal(request, response, filterChain);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(filterChain, never()).doFilter(any(), any());
        assertThat(responseWriter.toString()).contains("Invalid, revoked or expired API key");
    }

    @Test
    @DisplayName("Expired API key yields 401 Unauthorized")
    void expiredApiKey_yields401() throws ServletException, IOException {
        String rawKey = "taef_live_expiredkey1234567890";
        String hash = AppProvisioningService.hashKey(rawKey);

        Instant expiredAt = Instant.now().minus(1, ChronoUnit.HOURS);
        ApiKeyEntity expiredKey = new ApiKeyEntity("app_1", hash, "taef_live_expi", ApiKeyStatus.ACTIVE, Instant.now().minus(2, ChronoUnit.DAYS), expiredAt);
        when(request.getHeader("Authorization")).thenReturn("Bearer " + rawKey);
        when(apiKeyRepository.findByKeyHash(hash)).thenReturn(Optional.of(expiredKey));

        filter.doFilterInternal(request, response, filterChain);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(filterChain, never()).doFilter(any(), any());
        assertThat(responseWriter.toString()).contains("Invalid, revoked or expired API key");
    }

    @Test
    @DisplayName("Valid active API key establishes TenantContext and executes filterChain, then clears context")
    void validApiKey_setsTenantContext_andExecutesChain() throws ServletException, IOException {
        String rawKey = "taef_live_validkey12345678901234";
        String hash = AppProvisioningService.hashKey(rawKey);

        ApiKeyEntity validKey = new ApiKeyEntity("app_store_99", hash, "taef_live_vali", ApiKeyStatus.ACTIVE, Instant.now(), null);
        when(request.getHeader("Authorization")).thenReturn("Bearer " + rawKey);
        when(apiKeyRepository.findByKeyHash(hash)).thenReturn(Optional.of(validKey));

        // Intercept filterChain.doFilter to verify TenantContext is active inside the chain
        Mockito.doAnswer(invocation -> {
            assertThat(TenantContext.isPresent()).isTrue();
            assertThat(TenantContext.getCurrentTenant()).isEqualTo("app_store_99");
            return null;
        }).when(filterChain).doFilter(request, response);

        filter.doFilterInternal(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        // TenantContext must be guaranteed clean after request completion
        assertThat(TenantContext.isPresent()).isFalse();
    }

    @Test
    @DisplayName("Excluded routes like admin, health and diagnostics bypass filter")
    void excludedRoutes_shouldNotFilter() {
        when(request.getRequestURI()).thenReturn("/api/v1/admin/apps");
        assertThat(filter.shouldNotFilter(request)).isTrue();

        when(request.getRequestURI()).thenReturn("/health");
        assertThat(filter.shouldNotFilter(request)).isTrue();

        when(request.getRequestURI()).thenReturn("/api/products");
        assertThat(filter.shouldNotFilter(request)).isTrue();

        when(request.getRequestURI()).thenReturn("/api/v1/transactions");
        assertThat(filter.shouldNotFilter(request)).isFalse();
    }

    @Test
    @DisplayName("Master admin credential with AdminSecurityGuard attaches operator session and permits request")
    void validMasterKey_attachesOperatorSession_andPermitsRequest() throws ServletException, IOException {
        AdminSecurityGuard adminSecurityGuard = new AdminSecurityGuard("master_admin_secret_999");
        BearerAuthenticationFilter filterWithAdmin = new BearerAuthenticationFilter(apiKeyRepository, null, adminSecurityGuard);

        when(request.getHeader("Authorization")).thenReturn("Bearer master_admin_secret_999");

        filterWithAdmin.doFilterInternal(request, response, filterChain);

        verify(request).setAttribute(Mockito.eq("TAEF_DASHBOARD_SESSION"), any());
        verify(filterChain).doFilter(request, response);
        verify(response, never()).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }
}
