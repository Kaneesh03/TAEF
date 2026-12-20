package com.taef.server.api.v1;

import com.taef.core.engine.TransactionCoordinator;
import com.taef.core.model.TransactionState;
import com.taef.server.api.v1.dto.CreateTransactionV1Request;
import com.taef.server.api.v1.dto.CreateTransactionV1Response;
import com.taef.server.api.v1.dto.DashboardOverviewResponse;
import com.taef.server.api.v1.dto.ReportAmbiguousV1Request;
import com.taef.server.api.v1.dto.ReportAmbiguousV1Response;
import com.taef.server.api.v1.dto.TransactionItemV1Response;
import com.taef.server.api.v1.dto.TransactionListV1Response;
import com.taef.server.api.v1.dto.TransactionStatusV1Response;
import com.taef.server.engine.AutonomousRecoveryPipeline;
import com.taef.server.observability.TransactionAuditService;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import com.taef.server.security.TenantContext;
import org.springframework.beans.factory.annotation.Value;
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

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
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
    private final boolean workerEnabled;

    public TransactionV1Controller(
            TransactionCoordinator transactionCoordinator,
            TransactionRepository transactionRepository,
            AutonomousRecoveryPipeline autonomousRecoveryPipeline,
            TransactionAuditService transactionAuditService,
            @Value("${taef.recovery.worker.enabled:false}") boolean workerEnabled) {
        this.workerEnabled = workerEnabled;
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
        } else if (tx.getCurrentState() != TransactionState.IN_DOUBT) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ReportAmbiguousV1Response(
                    id, tx.getCurrentState(), false, "Transaction cannot enter IN_DOUBT from its current state."));
        }

        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new ReportAmbiguousV1Response(
                id,
                TransactionState.IN_DOUBT,
                workerEnabled,
                workerEnabled ? "IN_DOUBT. The recovery worker will check this transaction."
                        : "IN_DOUBT. Automatic recovery is disabled. Trigger recovery explicitly."
        ));
    }

    /** Verify a normal checkout without reporting a fictitious payment timeout. */
    @PostMapping("/{id}/verify")
    public ResponseEntity<?> verifyCheckout(@PathVariable("id") String id) {
        TransactionEntity tx = transactionRepository.findByTransactionIdAndAppId(parseUuid(id), resolveTenant())
                .orElseThrow(() -> new NoSuchElementException("Transaction not found"));
        if (tx.getCurrentState() != TransactionState.RUNNING) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("status", tx.getCurrentState()));
        }
        transactionCoordinator.transitionTo(id, TransactionState.IN_DOUBT, "Checkout submitted for participant verification");
        return ResponseEntity.ok(autonomousRecoveryPipeline.processTransaction(id));
    }

    @PostMapping("/{id}/recovery/trigger")
    public ResponseEntity<?> triggerRecovery(@PathVariable("id") String id) {
        UUID uuid = parseUuid(id);
        String tenantId = resolveTenant();

        // Enforce tenant ownership before triggering pipeline
        TransactionEntity tx = transactionRepository.findByTransactionIdAndAppId(uuid, tenantId)
                .orElseThrow(() -> new NoSuchElementException("Transaction not found"));
        if (tx.getCurrentState() != TransactionState.IN_DOUBT
                && tx.getCurrentState() != TransactionState.VERIFIED_SUCCESS
                && tx.getCurrentState() != TransactionState.VERIFIED_FAILURE) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "No pending recovery", "status", tx.getCurrentState()));
        }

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

    @GetMapping
    public ResponseEntity<TransactionListV1Response> listTransactions(
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "state", required = false) String state,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "10") int size) {
        String tenantId = resolveTenant();

        String sanitizedSearch = (search != null && !search.trim().isBlank()) ? search.trim() : null;
        String sanitizedState = (state != null && !state.trim().isBlank() && !state.equalsIgnoreCase("ALL")) ? state.trim().toUpperCase() : null;

        int pageNum = Math.max(0, page);
        int pageSize = Math.min(100, Math.max(1, size));

        Pageable pageable = PageRequest.of(pageNum, pageSize);
        Page<TransactionEntity> pageResult = transactionRepository.findTransactions(tenantId, sanitizedState, sanitizedSearch, pageable);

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

    @GetMapping("/overview")
    public ResponseEntity<DashboardOverviewResponse> getOverview() {
        String appId = resolveTenant();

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

        DashboardOverviewResponse response = new DashboardOverviewResponse(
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

        return ResponseEntity.ok(response);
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
