package com.taef.server.api.v1;

import com.taef.core.model.TransactionState;
import com.taef.server.api.v1.dto.DashboardAppSummaryResponse;
import com.taef.server.api.v1.dto.DashboardLoginRequest;
import com.taef.server.api.v1.dto.DashboardLoginResponse;
import com.taef.server.api.v1.dto.DashboardOverviewResponse;
import com.taef.server.api.v1.dto.ParticipantConfigV1Response;
import com.taef.server.api.v1.dto.TransactionItemV1Response;
import com.taef.server.api.v1.dto.TransactionListV1Response;
import com.taef.server.observability.TransactionAuditService;
import com.taef.server.participant.ParticipantConfigEntity;
import com.taef.server.participant.ParticipantConfigRepository;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import com.taef.server.security.AdminSecurityGuard;
import com.taef.server.security.AppEntity;
import com.taef.server.security.AppRepository;
import com.taef.server.security.DashboardSessionService;
import com.taef.server.security.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * REST API controller for the standalone TAEF Monitoring Dashboard.
 *
 * <p>Enforces:
 * <ul>
 *   <li><b>Dashboard Authentication:</b> Secure session tokens or master credentials; no persistent browser storage of tenant API keys.</li>
 *   <li><b>Strict Multi-Tenancy:</b> Operators can inspect any provisioned application; tenant users can observe only their assigned application.</li>
 *   <li><b>Read-Only Execution:</b> Strictly informational; cannot initiate arbitrary state transitions.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardV1Controller {

    private final TransactionRepository transactionRepository;
    private final AppRepository appRepository;
    private final ParticipantConfigRepository participantConfigRepository;
    private final TransactionAuditService transactionAuditService;
    private final DashboardSessionService dashboardSessionService;
    private final AdminSecurityGuard adminSecurityGuard;

    public DashboardV1Controller(
            TransactionRepository transactionRepository,
            AppRepository appRepository,
            ParticipantConfigRepository participantConfigRepository,
            TransactionAuditService transactionAuditService,
            DashboardSessionService dashboardSessionService,
            AdminSecurityGuard adminSecurityGuard) {
        this.transactionRepository = transactionRepository;
        this.appRepository = appRepository;
        this.participantConfigRepository = participantConfigRepository;
        this.transactionAuditService = transactionAuditService;
        this.dashboardSessionService = dashboardSessionService;
        this.adminSecurityGuard = adminSecurityGuard;
    }

    // -------------------------------------------------------------------------
    // Authentication & Session Management
    // -------------------------------------------------------------------------

    @PostMapping("/auth/login")
    public ResponseEntity<DashboardLoginResponse> login(@RequestBody DashboardLoginRequest request) {
        if (request == null || request.credential() == null || request.credential().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Credential must not be blank");
        }

        Optional<DashboardSessionService.DashboardSession> sessionOpt =
                dashboardSessionService.authenticate(request.credential());

        if (sessionOpt.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid operator or tenant credential");
        }

        DashboardSessionService.DashboardSession session = sessionOpt.get();
        return ResponseEntity.ok(new DashboardLoginResponse(
                session.token(),
                session.principal(),
                session.role(),
                session.authorizedAppIds(),
                session.expiresAt()
        ));
    }

    @GetMapping("/auth/me")
    public ResponseEntity<?> getCurrentUser(HttpServletRequest request) {
        DashboardSessionService.DashboardSession session = resolveSession(request);
        if (session == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Not authenticated");
        }
        return ResponseEntity.ok(Map.of(
                "authenticated", true,
                "principal", session.principal(),
                "role", session.role(),
                "authorizedAppIds", session.authorizedAppIds(),
                "expiresAt", session.expiresAt()
        ));
    }

    @PostMapping("/auth/logout")
    public ResponseEntity<?> logout(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer dash_sess_")) {
            String token = authHeader.substring("Bearer ".length()).trim();
            dashboardSessionService.revokeSession(token);
        }
        return ResponseEntity.ok(Map.of("message", "Logged out successfully"));
    }

    // -------------------------------------------------------------------------
    // Multi-Tenant Application Listing
    // -------------------------------------------------------------------------

    @GetMapping("/apps")
    public ResponseEntity<List<DashboardAppSummaryResponse>> listAuthorizedApps(HttpServletRequest request) {
        DashboardSessionService.DashboardSession session = resolveSession(request);
        if (session == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Dashboard authentication required");
        }

        List<AppEntity> allApps = appRepository.findAll();
        List<DashboardAppSummaryResponse> results = new ArrayList<>();

        for (AppEntity app : allApps) {
            if (session.isAuthorizedForApp(app.getAppId())) {
                long txCount = transactionRepository.countByAppId(app.getAppId());
                int participantCount = participantConfigRepository.findByAppId(app.getAppId()).size();
                results.add(new DashboardAppSummaryResponse(
                        app.getAppId(),
                        app.getName(),
                        app.getOwnerEmail(),
                        app.getCreatedAt(),
                        txCount,
                        participantCount
                ));
            }
        }

        return ResponseEntity.ok(results);
    }

    // -------------------------------------------------------------------------
    // Tenant-Scoped Monitoring Data
    // -------------------------------------------------------------------------

    @GetMapping("/tenants/{appId}/overview")
    public ResponseEntity<DashboardOverviewResponse> getTenantOverview(
            @PathVariable("appId") String appId,
            HttpServletRequest request) {
        verifyTenantAccess(request, appId);
        return ResponseEntity.ok(computeOverviewForApp(appId));
    }

    @GetMapping("/tenants/{appId}/transactions")
    public ResponseEntity<TransactionListV1Response> listTenantTransactions(
            @PathVariable("appId") String appId,
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "state", required = false) String state,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "10") int size,
            HttpServletRequest request) {
        verifyTenantAccess(request, appId);

        String sanitizedSearch = (search != null && !search.trim().isBlank()) ? search.trim() : null;
        String sanitizedState = (state != null && !state.trim().isBlank() && !state.equalsIgnoreCase("ALL")) ? state.trim().toUpperCase() : null;

        int pageNum = Math.max(0, page);
        int pageSize = Math.min(100, Math.max(1, size));

        Pageable pageable = PageRequest.of(pageNum, pageSize);
        Page<TransactionEntity> pageResult = transactionRepository.findTransactions(appId, sanitizedState, sanitizedSearch, pageable);

        List<TransactionItemV1Response> items = pageResult.getContent().stream()
                .map(this::toItemResponse)
                .toList();

        return ResponseEntity.ok(new TransactionListV1Response(
                items,
                pageResult.getNumber(),
                pageResult.getSize(),
                pageResult.getTotalElements(),
                pageResult.getTotalPages(),
                pageResult.hasNext(),
                pageResult.hasPrevious()
        ));
    }

    @GetMapping("/tenants/{appId}/transactions/{txId}/audit")
    public ResponseEntity<?> getTenantTransactionAudit(
            @PathVariable("appId") String appId,
            @PathVariable("txId") String txId,
            HttpServletRequest request) {
        verifyTenantAccess(request, appId);

        TransactionAuditService.TransactionAuditResponse audit =
                transactionAuditService.buildAuditTimeline(txId, appId);

        return ResponseEntity.ok(audit);
    }

    @GetMapping("/tenants/{appId}/participants")
    public ResponseEntity<List<ParticipantConfigV1Response>> listTenantParticipants(
            @PathVariable("appId") String appId,
            HttpServletRequest request) {
        verifyTenantAccess(request, appId);

        List<ParticipantConfigEntity> configs = participantConfigRepository.findByAppId(appId);
        List<ParticipantConfigV1Response> responses = configs.stream()
                .map(ParticipantConfigV1Response::fromEntity)
                .toList();

        return ResponseEntity.ok(responses);
    }

    // Backward-compatible fallback for direct tenant token queries
    @GetMapping("/overview")
    public ResponseEntity<DashboardOverviewResponse> getOverview(HttpServletRequest request) {
        String appId = resolveTenantFallback(request);
        return ResponseEntity.ok(computeOverviewForApp(appId));
    }

    // -------------------------------------------------------------------------
    // Internal Helper Methods
    // -------------------------------------------------------------------------

    private void verifyTenantAccess(HttpServletRequest request, String targetAppId) {
        DashboardSessionService.DashboardSession session = resolveSession(request);
        if (session == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Dashboard authentication required");
        }

        if (!session.isAuthorizedForApp(targetAppId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied to application: " + targetAppId);
        }

        // Verify that the requested app actually exists
        if (!appRepository.existsById(targetAppId) && !"default_app".equals(targetAppId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Application not found: " + targetAppId);
        }
    }

    private DashboardOverviewResponse computeOverviewForApp(String appId) {
        List<Object[]> stateCounts = transactionRepository.countByStateForApp(appId);
        Map<String, Long> countsMap = new HashMap<>();
        long totalCount = 0;

        for (Object[] row : stateCounts) {
            if (row != null && row.length >= 2) {
                String stateStr = row[0] != null ? row[0].toString() : "UNKNOWN";
                long count = row[1] instanceof Number num ? num.longValue() : 0L;
                countsMap.put(stateStr, count);
                totalCount += count;
            }
        }

        long waitingCount = countsMap.getOrDefault("IN_DOUBT", 0L);
        long manualEscalationCount = countsMap.getOrDefault("MANUAL_ESCALATION", 0L);
        long recoveredCompletedCount = countsMap.getOrDefault("COMPLETED", 0L);
        long recoveredCompensatedCount = countsMap.getOrDefault("COMPENSATED", 0L);
        long runningCount = countsMap.getOrDefault("RUNNING", 0L);

        return new DashboardOverviewResponse(
                appId,
                totalCount,
                countsMap,
                waitingCount,
                manualEscalationCount,
                recoveredCompletedCount,
                recoveredCompensatedCount,
                runningCount,
                Instant.now()
        );
    }

    private DashboardSessionService.DashboardSession resolveSession(HttpServletRequest request) {
        // 1. Check request attribute populated by BearerAuthenticationFilter
        Object attr = request.getAttribute("TAEF_DASHBOARD_SESSION");
        if (attr instanceof DashboardSessionService.DashboardSession s) {
            return s;
        }

        // 2. Direct inspection of Authorization header
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String raw = authHeader.substring("Bearer ".length()).trim();
            if (raw.startsWith("dash_sess_") && dashboardSessionService != null) {
                return dashboardSessionService.getSession(raw).orElse(null);
            }
            if (adminSecurityGuard != null && adminSecurityGuard.isAuthorized(authHeader)) {
                return new DashboardSessionService.DashboardSession(
                        "operator_master",
                        "admin",
                        "OPERATOR",
                        List.of("*"),
                        Instant.now(),
                        Instant.now().plus(java.time.Duration.ofHours(24))
                );
            }
        }

        // 3. Fallback to TenantContext if an API key was used
        if (TenantContext.isPresent()) {
            String current = TenantContext.getCurrentTenant();
            return new DashboardSessionService.DashboardSession(
                    "tenant_token",
                    current,
                    "TENANT_VIEWER",
                    List.of(current),
                    Instant.now(),
                    Instant.now().plus(java.time.Duration.ofHours(1))
            );
        }

        return null;
    }

    private String resolveTenantFallback(HttpServletRequest request) {
        DashboardSessionService.DashboardSession session = resolveSession(request);
        if (session != null && !session.authorizedAppIds().isEmpty()) {
            if (session.authorizedAppIds().contains("*")) {
                return "app_nexa_ecommerce";
            }
            return session.authorizedAppIds().get(0);
        }
        if (TenantContext.isPresent()) {
            return TenantContext.getCurrentTenant();
        }
        return "default_app";
    }

    private TransactionItemV1Response toItemResponse(TransactionEntity tx) {
        String recoveryStatus = switch (tx.getCurrentState()) {
            case COMPLETED -> "COMPLETED";
            case COMPENSATED -> "COMPENSATED";
            case IN_DOUBT -> "WAITING_RECOVERY";
            case MANUAL_ESCALATION -> "MANUAL_ESCALATION";
            case RUNNING -> "IN_PROGRESS";
            case CREATED -> "PENDING";
            default -> tx.getCurrentState().name();
        };

        return new TransactionItemV1Response(
                tx.getTransactionId().toString(),
                tx.getOrderId(),
                tx.getAppId(),
                tx.getCurrentState(),
                tx.getRetryCount(),
                tx.getNextRetryAt(),
                tx.getCreatedAt(),
                tx.getUpdatedAt(),
                recoveryStatus
        );
    }
}
