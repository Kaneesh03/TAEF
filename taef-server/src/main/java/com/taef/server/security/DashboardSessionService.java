package com.taef.server.security;

import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Service managing dashboard user authentication and short-lived session tokens.
 *
 * <p>Enforces:
 * <ul>
 *   <li><b>Separation of Credentials:</b> Tenant application API keys are not exposed as persistent browser credentials.
 *       Instead, dashboard logins produce scoped session tokens (dash_sess_*).</li>
 *   <li><b>Role-Based Multi-Tenancy:</b> Operators with master admin credentials gain system-wide observation rights (*),
 *       while tenant credentials produce sessions strictly confined to that tenant's app_id.</li>
 * </ul>
 */
@Service
public class DashboardSessionService {

    private static final Duration SESSION_DURATION = Duration.ofHours(8);

    private final AdminSecurityGuard adminSecurityGuard;
    private final ApiKeyRepository apiKeyRepository;
    private final Map<String, DashboardSession> activeSessions = new ConcurrentHashMap<>();

    public DashboardSessionService(
            AdminSecurityGuard adminSecurityGuard,
            ApiKeyRepository apiKeyRepository) {
        this.adminSecurityGuard = adminSecurityGuard;
        this.apiKeyRepository = apiKeyRepository;
    }

    public Optional<DashboardSession> authenticate(String credential) {
        if (credential == null || credential.isBlank()) {
            return Optional.empty();
        }

        String trimmed = credential.trim();

        // 1. Check Master Admin Credential
        if (adminSecurityGuard.isAuthorized("Bearer " + trimmed)) {
            String token = "dash_sess_" + UUID.randomUUID().toString().replace("-", "");
            Instant now = Instant.now();
            DashboardSession session = new DashboardSession(
                    token,
                    "admin",
                    "OPERATOR",
                    List.of("*"),
                    now,
                    now.plus(SESSION_DURATION)
            );
            activeSessions.put(token, session);
            return Optional.of(session);
        }

        // 2. Check Application API Key
        try {
            String keyHash = AppProvisioningService.hashKey(trimmed);
            Optional<ApiKeyEntity> keyOpt = apiKeyRepository.findByKeyHash(keyHash);
            if (keyOpt.isPresent() && keyOpt.get().isValidAt(Instant.now())) {
                ApiKeyEntity apiKey = keyOpt.get();
                String token = "dash_sess_" + UUID.randomUUID().toString().replace("-", "");
                Instant now = Instant.now();
                DashboardSession session = new DashboardSession(
                        token,
                        apiKey.getAppId(),
                        "TENANT_VIEWER",
                        List.of(apiKey.getAppId()),
                        now,
                        now.plus(SESSION_DURATION)
                );
                activeSessions.put(token, session);
                return Optional.of(session);
            }
        } catch (Exception ignored) {
        }

        return Optional.empty();
    }

    public Optional<DashboardSession> getSession(String token) {
        if (token == null || !token.startsWith("dash_sess_")) {
            return Optional.empty();
        }
        DashboardSession session = activeSessions.get(token);
        if (session == null) {
            return Optional.empty();
        }
        if (session.isExpired()) {
            activeSessions.remove(token);
            return Optional.empty();
        }
        return Optional.of(session);
    }

    public void revokeSession(String token) {
        if (token != null) {
            activeSessions.remove(token);
        }
    }

    public record DashboardSession(
            String token,
            String principal,
            String role,
            List<String> authorizedAppIds,
            Instant createdAt,
            Instant expiresAt
    ) {
        public boolean isExpired() {
            return Instant.now().isAfter(expiresAt);
        }

        public boolean isAuthorizedForApp(String appId) {
            if (isExpired()) return false;
            if (authorizedAppIds.contains("*")) return true;
            return appId != null && authorizedAppIds.contains(appId);
        }
    }
}

