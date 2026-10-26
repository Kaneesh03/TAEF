package com.taef.server.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.Optional;

/**
 * Servlet filter that authenticates public API requests (under {@code /api/v1/**}) using
 * {@code Authorization: Bearer <api-key>}.
 *
 * <p>Validates the SHA-256 hash of the presented API key against {@link ApiKeyRepository},
 * establishes the {@link TenantContext} for the duration of the request, and guarantees context
 * clearance in a {@code finally} block.
 *
 * <p>Redacts raw API key values in log statements to prevent secret leakage.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 50)
public class BearerAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(BearerAuthenticationFilter.class);
    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    private final ApiKeyRepository apiKeyRepository;

    public BearerAuthenticationFilter(ApiKeyRepository apiKeyRepository) {
        this.apiKeyRepository = apiKeyRepository;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();

        // Admin endpoints are authenticated by dedicated admin guard
        if (path.startsWith("/api/v1/admin")) {
            return true;
        }

        // Public infrastructure and demo endpoints
        if (path.startsWith("/actuator") ||
                path.startsWith("/health") ||
                path.startsWith("/diagnostics") ||
                path.startsWith("/demo") ||
                path.startsWith("/api/products")) {
            return true;
        }

        // Only filter /api/v1/ routes
        return !path.startsWith("/api/v1");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String authHeader = request.getHeader(AUTHORIZATION_HEADER);

        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            sendUnauthorized(response, "Missing or invalid Bearer token");
            return;
        }

        String rawToken = authHeader.substring(BEARER_PREFIX.length()).trim();
        if (rawToken.isBlank()) {
            sendUnauthorized(response, "Missing or invalid Bearer token");
            return;
        }

        String keyHash;
        try {
            keyHash = AppProvisioningService.hashKey(rawToken);
        } catch (Exception e) {
            sendUnauthorized(response, "Invalid token format");
            return;
        }

        Optional<ApiKeyEntity> keyOpt = apiKeyRepository.findByKeyHash(keyHash);
        if (keyOpt.isEmpty() || !keyOpt.get().isValidAt(Instant.now())) {
            String prefix = rawToken.length() >= 12 ? rawToken.substring(0, 12) + "..." : "[REDACTED]";
            log.warn("Rejected unauthorized request to '{}' with invalid/expired key prefix='{}'",
                    request.getRequestURI(), prefix);
            sendUnauthorized(response, "Invalid, revoked or expired API key");
            return;
        }

        ApiKeyEntity apiKey = keyOpt.get();
        TenantContext.setCurrentTenant(apiKey.getAppId());

        try {
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    private void sendUnauthorized(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(String.format("{\"error\":\"Unauthorized\",\"message\":\"%s\"}", message));
    }
}
