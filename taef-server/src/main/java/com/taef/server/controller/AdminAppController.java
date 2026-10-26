package com.taef.server.controller;

import com.taef.server.security.AdminSecurityGuard;
import com.taef.server.security.AppEntity;
import com.taef.server.security.AppProvisioningService;
import com.taef.server.security.AppRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Administrative controller for provisioning client applications, issuing API keys,
 * rotating keys with optional grace periods, and revoking credentials.
 *
 * <p>Protected strictly by {@link AdminSecurityGuard} requiring master admin credentials.
 */
@RestController
@RequestMapping("/api/v1/admin/apps")
public class AdminAppController {

    private final AppProvisioningService provisioningService;
    private final AppRepository appRepository;
    private final AdminSecurityGuard adminSecurityGuard;

    public AdminAppController(
            AppProvisioningService provisioningService,
            AppRepository appRepository,
            AdminSecurityGuard adminSecurityGuard) {
        this.provisioningService = provisioningService;
        this.appRepository = appRepository;
        this.adminSecurityGuard = adminSecurityGuard;
    }

    @PostMapping
    public ResponseEntity<?> provisionApp(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody ProvisionAppRequest request) {
        if (!adminSecurityGuard.isAuthorized(authHeader)) {
            return forbidden();
        }

        if (request == null || request.name() == null || request.name().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "BadRequest", "message", "name must not be blank"));
        }
        if (request.ownerEmail() == null || request.ownerEmail().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "BadRequest", "message", "ownerEmail must not be blank"));
        }

        AppProvisioningService.ProvisioningResult result =
                provisioningService.provisionApp(request.name(), request.ownerEmail());

        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    @PostMapping("/{appId}/keys/rotate")
    public ResponseEntity<?> rotateKey(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable("appId") String appId,
            @RequestBody(required = false) RotateKeyRequest request) {
        if (!adminSecurityGuard.isAuthorized(authHeader)) {
            return forbidden();
        }

        Duration gracePeriod = null;
        if (request != null && request.gracePeriodSeconds() != null && request.gracePeriodSeconds() > 0) {
            gracePeriod = Duration.ofSeconds(request.gracePeriodSeconds());
        }

        AppProvisioningService.RotateKeyResult result = provisioningService.rotateKey(appId, gracePeriod);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/{appId}/keys/revoke")
    public ResponseEntity<?> revokeKeys(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable("appId") String appId,
            @RequestBody(required = false) RevokeKeyRequest request) {
        if (!adminSecurityGuard.isAuthorized(authHeader)) {
            return forbidden();
        }

        if (request != null && request.keyId() != null) {
            provisioningService.revokeKey(appId, request.keyId());
        } else {
            provisioningService.revokeAllKeys(appId);
        }

        return ResponseEntity.ok(Map.of("status", "REVOKED", "appId", appId));
    }

    @GetMapping
    public ResponseEntity<?> listApps(
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        if (!adminSecurityGuard.isAuthorized(authHeader)) {
            return forbidden();
        }

        List<AppEntity> apps = appRepository.findAll();
        return ResponseEntity.ok(apps);
    }

    private ResponseEntity<?> forbidden() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("error", "Forbidden", "message", "Invalid administrative master credential"));
    }

    public record ProvisionAppRequest(String name, String ownerEmail) {}

    public record RotateKeyRequest(Long gracePeriodSeconds) {}

    public record RevokeKeyRequest(Long keyId) {}
}
