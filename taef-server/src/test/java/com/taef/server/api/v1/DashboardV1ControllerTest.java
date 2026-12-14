package com.taef.server.api.v1;

import com.taef.server.api.v1.dto.DashboardAppSummaryResponse;
import com.taef.server.api.v1.dto.DashboardLoginRequest;
import com.taef.server.api.v1.dto.DashboardLoginResponse;
import com.taef.server.api.v1.dto.DashboardOverviewResponse;
import com.taef.server.observability.TransactionAuditService;
import com.taef.server.participant.ParticipantConfigRepository;
import com.taef.server.persistence.TransactionRepository;
import com.taef.server.security.AdminSecurityGuard;
import com.taef.server.security.AppEntity;
import com.taef.server.security.AppRepository;
import com.taef.server.security.DashboardSessionService;
import com.taef.server.security.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DashboardV1ControllerTest {

    private TransactionRepository transactionRepository;
    private AppRepository appRepository;
    private ParticipantConfigRepository participantConfigRepository;
    private TransactionAuditService transactionAuditService;
    private DashboardSessionService dashboardSessionService;
    private AdminSecurityGuard adminSecurityGuard;
    private HttpServletRequest request;

    private DashboardV1Controller controller;

    private static final String TENANT_X = "app_tenant_xxx";
    private static final String TENANT_Y = "app_tenant_yyy";

    @BeforeEach
    void setUp() {
        transactionRepository = Mockito.mock(TransactionRepository.class);
        appRepository = Mockito.mock(AppRepository.class);
        participantConfigRepository = Mockito.mock(ParticipantConfigRepository.class);
        transactionAuditService = Mockito.mock(TransactionAuditService.class);
        dashboardSessionService = Mockito.mock(DashboardSessionService.class);
        adminSecurityGuard = Mockito.mock(AdminSecurityGuard.class);
        request = Mockito.mock(HttpServletRequest.class);

        controller = new DashboardV1Controller(
                transactionRepository,
                appRepository,
                participantConfigRepository,
                transactionAuditService,
                dashboardSessionService,
                adminSecurityGuard
        );

        TenantContext.setCurrentTenant(TENANT_X);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Login with valid master credential returns token with OPERATOR role and all apps access")
    void login_validOperatorCredential_returnsSession() {
        DashboardSessionService.DashboardSession session = new DashboardSessionService.DashboardSession(
                "dash_sess_12345",
                "admin",
                "OPERATOR",
                List.of("*"),
                Instant.now(),
                Instant.now().plusSeconds(3600)
        );
        when(dashboardSessionService.authenticate("valid_secret")).thenReturn(Optional.of(session));

        ResponseEntity<DashboardLoginResponse> response = controller.login(new DashboardLoginRequest("valid_secret"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        DashboardLoginResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.token()).isEqualTo("dash_sess_12345");
        assertThat(body.role()).isEqualTo("OPERATOR");
        assertThat(body.authorizedAppIds()).contains("*");
    }

    @Test
    @DisplayName("Login with invalid credential throws 401 Unauthorized")
    void login_invalidCredential_throws401() {
        when(dashboardSessionService.authenticate(anyString())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.login(new DashboardLoginRequest("wrong_pass")))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("401");
    }

    @Test
    @DisplayName("List apps returns all apps for operator session")
    void listApps_operatorSession_returnsAllApps() {
        DashboardSessionService.DashboardSession session = new DashboardSessionService.DashboardSession(
                "dash_sess_op", "admin", "OPERATOR", List.of("*"), Instant.now(), Instant.now().plusSeconds(3600)
        );
        when(request.getAttribute("TAEF_DASHBOARD_SESSION")).thenReturn(session);

        AppEntity app1 = new AppEntity("app1", "App One", "one@taef.local");
        AppEntity app2 = new AppEntity("app2", "App Two", "two@taef.local");
        when(appRepository.findAll()).thenReturn(List.of(app1, app2));
        when(transactionRepository.countByAppId("app1")).thenReturn(10L);
        when(transactionRepository.countByAppId("app2")).thenReturn(5L);

        ResponseEntity<List<DashboardAppSummaryResponse>> response = controller.listAuthorizedApps(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<DashboardAppSummaryResponse> apps = response.getBody();
        assertThat(apps).isNotNull();
        assertThat(apps).hasSize(2);
        assertThat(apps.get(0).appId()).isEqualTo("app1");
        assertThat(apps.get(0).totalTransactions()).isEqualTo(10L);
        assertThat(apps.get(1).appId()).isEqualTo("app2");
    }

    @Test
    @DisplayName("List apps filters strictly to authorized tenant for tenant viewer session")
    void listApps_tenantViewerSession_filtersUnauthorizedApps() {
        DashboardSessionService.DashboardSession session = new DashboardSessionService.DashboardSession(
                "dash_sess_view", "user", "TENANT_VIEWER", List.of("app1"), Instant.now(), Instant.now().plusSeconds(3600)
        );
        when(request.getAttribute("TAEF_DASHBOARD_SESSION")).thenReturn(session);

        AppEntity app1 = new AppEntity("app1", "App One", "one@taef.local");
        AppEntity app2 = new AppEntity("app2", "App Two", "two@taef.local");
        when(appRepository.findAll()).thenReturn(List.of(app1, app2));
        when(transactionRepository.countByAppId("app1")).thenReturn(10L);

        ResponseEntity<List<DashboardAppSummaryResponse>> response = controller.listAuthorizedApps(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<DashboardAppSummaryResponse> apps = response.getBody();
        assertThat(apps).isNotNull();
        assertThat(apps).hasSize(1);
        assertThat(apps.get(0).appId()).isEqualTo("app1");
    }

    @Test
    @DisplayName("Cross-tenant overview access by restricted session throws 403 Forbidden")
    void getTenantOverview_crossTenantRestricted_throws403() {
        DashboardSessionService.DashboardSession session = new DashboardSessionService.DashboardSession(
                "dash_sess_view", "user", "TENANT_VIEWER", List.of(TENANT_X), Instant.now(), Instant.now().plusSeconds(3600)
        );
        when(request.getAttribute("TAEF_DASHBOARD_SESSION")).thenReturn(session);

        assertThatThrownBy(() -> controller.getTenantOverview(TENANT_Y, request))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("403");
    }

    @Test
    @DisplayName("Authorized tenant overview returns metrics correctly")
    void getTenantOverview_authorizedTenant_returnsMetrics() {
        DashboardSessionService.DashboardSession session = new DashboardSessionService.DashboardSession(
                "dash_sess_view", "user", "TENANT_VIEWER", List.of(TENANT_X), Instant.now(), Instant.now().plusSeconds(3600)
        );
        when(request.getAttribute("TAEF_DASHBOARD_SESSION")).thenReturn(session);
        when(appRepository.existsById(TENANT_X)).thenReturn(true);

        List<Object[]> counts = List.of(
                new Object[]{"COMPLETED", 12L},
                new Object[]{"IN_DOUBT", 2L}
        );
        when(transactionRepository.countByStateForApp(TENANT_X)).thenReturn(counts);

        ResponseEntity<DashboardOverviewResponse> response = controller.getTenantOverview(TENANT_X, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        DashboardOverviewResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.appId()).isEqualTo(TENANT_X);
        assertThat(body.totalTransactions()).isEqualTo(14L);
        assertThat(body.recoveredCompletedCount()).isEqualTo(12L);
        assertThat(body.waitingCount()).isEqualTo(2L);
    }
}
