package com.taef.server.controller;

import com.taef.server.observability.TransactionAuditService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing unified transaction audit timelines.
 */
@RestController
@RequestMapping("/transactions")
public class TransactionAuditController {

    private final TransactionAuditService transactionAuditService;

    public TransactionAuditController(TransactionAuditService transactionAuditService) {
        this.transactionAuditService = transactionAuditService;
    }

    @GetMapping("/{id}/audit")
    public ResponseEntity<TransactionAuditService.TransactionAuditResponse> getTransactionAudit(
            @PathVariable("id") String id) {
        TransactionAuditService.TransactionAuditResponse response =
                transactionAuditService.buildAuditTimeline(id);
        return ResponseEntity.ok(response);
    }
}
