package com.taef.server.api.v1;

import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.TransactionState;
import com.taef.server.api.v1.dto.CreateTransactionV1Request;
import com.taef.server.api.v1.dto.CreateTransactionV1Response;
import com.taef.server.api.v1.dto.ReportAmbiguousV1Request;
import com.taef.server.api.v1.dto.ReportAmbiguousV1Response;
import com.taef.server.api.v1.dto.TransactionStatusV1Response;
import com.taef.server.engine.AutonomousRecoveryPipeline;
import com.taef.server.observability.TransactionAuditService;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import com.taef.server.security.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * Versioned public REST API for external applications integrating with TAEF middleware.
 *
 * <p>Enforces:
 * <ul>
 *   <li><b>Tenant Isolation:</b> All operations are strictly scoped to the authenticated tenant (app_id).
 *       Cross-tenant access attempts return HTTP 404 (information hiding).</li>
 *   <li><b>State Machine Encapsulation:</b> Clients cannot directly force arbitrary internal state transitions;
 *       transitions occur strictly through deterministic business lifecycle triggers (e.g. reporting ambiguous timeout).</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/transactions")
public class TransactionV1Controller {

    private final TransactionCoordinator transactionCoordinator;
    private final TransactionRepository transactionRepository;
    private final AutonomousRecoveryPipeline autonomousRecoveryPipeline;
    private final TransactionAuditService transactionAuditService;

    public TransactionV1Controller(
            TransactionCoordinator transactionCoordinator,
            TransactionRepository transactionRepository,
            AutonomousRecoveryPipeline autonomousRecoveryPipeline,
            TransactionAuditService transactionAuditService) {
        this.transactionCoordinator = transactionCoordinator;
        this.transactionRepository = transactionRepository;
        this.autonomousRecoveryPipeline = autonomousRecoveryPipeline;
        this.transactionAuditService = transactionAuditService;
    }

    @PostMapping
    public ResponseEntity<?> registerTransaction(@RequestBody CreateTransactionV1Request request) {
        String tenantId = resolveTenant();

        if (request == null || request.externalReferenceId() == null || request.externalReferenceId().isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "BadRequest", "message", "externalReferenceId must not be blank"));
        }

        String txId = transactionCoordinator.createTransaction(request.externalReferenceId(), request.resourceLocks());
        transactionCoordinator.transitionTo(txId, TransactionState.RUNNING, "Registered external transaction execution");

        return ResponseEntity.status(HttpStatus.CREATED).body(new CreateTransactionV1Response(
                txId,
                request.externalReferenceId(),
                TransactionState.RUNNING,
                Instant.now()
        ));
    }

    @PostMapping("/{id}/ambiguous")
    public ResponseEntity<?> reportAmbiguousOutcome(
            @PathVariable("id") String id,
            @RequestBody(required = false) ReportAmbiguousV1Request request) {
        UUID uuid = parseUuid(id);
        String tenantId = resolveTenant();

        TransactionEntity tx = transactionRepository.findByTransactionIdAndAppId(uuid, tenantId)
                .orElseThrow(() -> new NoSuchElementException("Transaction not found"));

        String reason = (request != null && request.failureReason() != null && !request.failureReason().isBlank())
                ? request.failureReason().trim()
                : "Ambiguous participant outcome reported by client";

        if (tx.getCurrentState() == TransactionState.RUNNING) {
            transactionCoordinator.transitionTo(id, TransactionState.IN_DOUBT, reason);
        }

        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new ReportAmbiguousV1Response(
                id,
                TransactionState.IN_DOUBT,
                true,
                "Transaction marked IN_DOUBT. Autonomous recovery pipeline engaged."
        ));
    }

    @PostMapping("/{id}/recovery/trigger")
    public ResponseEntity<?> triggerRecovery(@PathVariable("id") String id) {
        UUID uuid = parseUuid(id);
        String tenantId = resolveTenant();

        // Enforce tenant ownership before triggering pipeline
        transactionRepository.findByTransactionIdAndAppId(uuid, tenantId)
                .orElseThrow(() -> new NoSuchElementException("Transaction not found"));

        AutonomousRecoveryPipeline.RecoveryPipelineResult result =
                autonomousRecoveryPipeline.processTransaction(id);

        return ResponseEntity.ok(result);
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getTransactionStatus(@PathVariable("id") String id) {
        UUID uuid = parseUuid(id);
        String tenantId = resolveTenant();

        TransactionEntity tx = transactionRepository.findByTransactionIdAndAppId(uuid, tenantId)
                .orElseThrow(() -> new NoSuchElementException("Transaction not found"));

        return ResponseEntity.ok(new TransactionStatusV1Response(
                tx.getTransactionId().toString(),
                tx.getOrderId(),
                tx.getAppId(),
                tx.getCurrentState(),
                tx.getRetryCount(),
                tx.getCreatedAt(),
                tx.getUpdatedAt(),
                tx.getNextRetryAt()
        ));
    }

    @GetMapping("/{id}/audit")
    public ResponseEntity<?> getTransactionAudit(@PathVariable("id") String id) {
        String tenantId = resolveTenant();
        TransactionAuditService.TransactionAuditResponse audit =
                transactionAuditService.buildAuditTimeline(id, tenantId);

        return ResponseEntity.ok(audit);
    }

    private String resolveTenant() {
        if (TenantContext.isPresent()) {
            return TenantContext.getCurrentTenant();
        }
        return "default_app";
    }

    private UUID parseUuid(String id) {
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new NoSuchElementException("Transaction not found");
        }
    }
}
