package com.taef.server.api.v1;

import com.taef.server.api.v1.dto.ParticipantConfigV1Response;
import com.taef.server.api.v1.dto.RegisterParticipantV1Request;
import com.taef.server.participant.ParticipantConfigEntity;
import com.taef.server.participant.ParticipantConfigRepository;
import com.taef.server.security.SSRFProtectionEngine;
import com.taef.server.security.SsrfProtectionException;
import com.taef.server.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ParticipantConfigControllerTest {

    private ParticipantConfigRepository repository;
    private SSRFProtectionEngine ssrfEngine;
    private ParticipantConfigController controller;

    @BeforeEach
    void setUp() {
        repository = Mockito.mock(ParticipantConfigRepository.class);
        ssrfEngine = new SSRFProtectionEngine(false, false);
        controller = new ParticipantConfigController(repository, ssrfEngine);
        TenantContext.setCurrentTenant("test_tenant_app");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Register participant with valid public IP returns 201 Created")
    void registerParticipant_validRequest_returns201Created() {
        RegisterParticipantV1Request request = new RegisterParticipantV1Request(
                "payment_gateway",
                "https://93.184.216.34",
                "/orders/{transactionId}/status",
                "/orders/{transactionId}/cancel",
                "CONFIRM,CANCEL",
                0.9,
                3000
        );

        when(repository.findByAppIdAndParticipantId("test_tenant_app", "payment_gateway"))
                .thenReturn(Optional.empty());

        when(repository.save(any(ParticipantConfigEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ResponseEntity<ParticipantConfigV1Response> response = controller.registerOrUpdateParticipant(request);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("payment_gateway", response.getBody().participantId());
        assertEquals("https://93.184.216.34", response.getBody().baseUrl());
        assertTrue(response.getBody().supportedActions().contains("CONFIRM"));
        assertTrue(response.getBody().supportedActions().contains("CANCEL"));
    }

    @Test
    @DisplayName("Register participant targeting cloud metadata triggers SSRF exception")
    void registerParticipant_cloudMetadataUrl_throwsSsrfException() {
        RegisterParticipantV1Request request = new RegisterParticipantV1Request(
                "evil_adapter",
                "http://169.254.169.254",
                "/status",
                null,
                "CONFIRM",
                0.8,
                3000
        );

        assertThrows(SsrfProtectionException.class, () -> controller.registerOrUpdateParticipant(request));
    }

    @Test
    @DisplayName("Register participant targeting loopback triggers SSRF exception")
    void registerParticipant_loopbackUrl_throwsSsrfException() {
        RegisterParticipantV1Request request = new RegisterParticipantV1Request(
                "evil_adapter",
                "http://127.0.0.1:8080",
                "/status",
                null,
                "CONFIRM",
                0.8,
                3000
        );

        assertThrows(SsrfProtectionException.class, () -> controller.registerOrUpdateParticipant(request));
    }

    @Test
    @DisplayName("Missing tenant context throws 401 Unauthorized")
    void registerParticipant_noTenantContext_throws401Unauthorized() {
        TenantContext.clear();
        RegisterParticipantV1Request request = new RegisterParticipantV1Request(
                "gateway",
                "https://93.184.216.34",
                "/status",
                null,
                null,
                null,
                null
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.registerOrUpdateParticipant(request));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    @DisplayName("List participants returns tenant-scoped list")
    void listParticipants_returnsTenantScopedList() {
        ParticipantConfigEntity p1 = new ParticipantConfigEntity("test_tenant_app", "p1", "https://93.184.216.34", "/status", null, "CONFIRM", 0.8, 3000);
        ParticipantConfigEntity p2 = new ParticipantConfigEntity("test_tenant_app", "p2", "https://93.184.216.34", "/status", null, "CANCEL", 0.8, 3000);

        when(repository.findByAppId("test_tenant_app")).thenReturn(List.of(p1, p2));

        ResponseEntity<List<ParticipantConfigV1Response>> response = controller.listParticipants();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(2, response.getBody().size());
    }

    @Test
    @DisplayName("Get participant returns 200 OK when found")
    void getParticipant_existing_returns200Ok() {
        ParticipantConfigEntity p1 = new ParticipantConfigEntity("test_tenant_app", "p1", "https://93.184.216.34", "/status", null, "CONFIRM", 0.8, 3000);
        when(repository.findByAppIdAndParticipantId("test_tenant_app", "p1")).thenReturn(Optional.of(p1));

        ResponseEntity<ParticipantConfigV1Response> response = controller.getParticipant("p1");

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("p1", response.getBody().participantId());
    }

    @Test
    @DisplayName("Get non-existent or other tenant's participant throws 404 Not Found")
    void getParticipant_notFound_throws404NotFound() {
        when(repository.findByAppIdAndParticipantId("test_tenant_app", "unknown")).thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.getParticipant("unknown"));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    @Test
    @DisplayName("Delete participant returns 204 No Content when found")
    void deleteParticipant_existing_returns204NoContent() {
        when(repository.existsByAppIdAndParticipantId("test_tenant_app", "p1")).thenReturn(true);

        ResponseEntity<Void> response = controller.deleteParticipant("p1");

        assertEquals(HttpStatus.NO_CONTENT, response.getStatusCode());
        verify(repository).deleteByAppIdAndParticipantId("test_tenant_app", "p1");
    }

    @Test
    @DisplayName("Delete non-existent participant throws 404 Not Found")
    void deleteParticipant_notFound_throws404NotFound() {
        when(repository.existsByAppIdAndParticipantId("test_tenant_app", "unknown")).thenReturn(false);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.deleteParticipant("unknown"));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }
}
