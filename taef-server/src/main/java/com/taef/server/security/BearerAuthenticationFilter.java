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
    private final DashboardSessionService dashboardSessionService;
    private final AdminSecurityGuard adminSecurityGuard;

    public BearerAuthenticationFilter(ApiKeyRepository apiKeyRepository) {
        this(apiKeyRepository, null, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public BearerAuthenticationFilter(
            ApiKeyRepository apiKeyRepository,
            @org.springframework.beans.factory.annotation.Autowired(required = false) DashboardSessionService dashboardSessionService,
            @org.springframework.beans.factory.annotation.Autowired(required = false) AdminSecurityGuard adminSecurityGuard) {
        this.apiKeyRepository = apiKeyRepository;
        this.dashboardSessionService = dashboardSessionService;
        this.adminSecurityGuard = adminSecurityGuard;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Never filter CORS preflight OPTIONS requests
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        String path = request.getRequestURI();

        // Admin endpoints are authenticated by dedicated admin guard
        if (path.startsWith("/api/v1/admin")) {
            return true;
        }

        // Public login endpoint for the dashboard
        if (path.startsWith("/api/v1/dashboard/auth/login")) {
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

        // 1. Dashboard Session Token (dash_sess_*)
        if (rawToken.startsWith("dash_sess_") && dashboardSessionService != null) {
            Optional<DashboardSessionService.DashboardSession> sessionOpt = dashboardSessionService.getSession(rawToken);
            if (sessionOpt.isEmpty()) {
                sendUnauthorized(response, "Invalid or expired dashboard session token");
                return;
            }
            DashboardSessionService.DashboardSession session = sessionOpt.get();
            request.setAttribute("TAEF_DASHBOARD_SESSION", session);
            if (session.authorizedAppIds().size() == 1 && !session.authorizedAppIds().contains("*")) {
                TenantContext.setCurrentTenant(session.authorizedAppIds().get(0));
            }
            try {
                filterChain.doFilter(request, response);
            } finally {
                TenantContext.clear();
            }
            return;
        }

        // 2. Master Admin Credential (Operator)
        if (adminSecurityGuard != null && adminSecurityGuard.isAuthorized(authHeader)) {
            DashboardSessionService.DashboardSession operatorSession = new DashboardSessionService.DashboardSession(
                    "operator_master",
                    "admin",
                    "OPERATOR",
                    java.util.List.of("*"),
                    Instant.now(),
                    Instant.now().plus(java.time.Duration.ofHours(24))
            );
            request.setAttribute("TAEF_DASHBOARD_SESSION", operatorSession);
            try {
                filterChain.doFilter(request, response);
            } finally {
                TenantContext.clear();
            }
            return;
        }

        // 3. Application API Key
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
