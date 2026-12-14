package com.taef.server.api.v1.dto;

import java.time.Instant;
import java.util.Map;

/**
 * Aggregated metrics and status breakdown for a tenant's transaction monitoring dashboard.
 */
public record DashboardOverviewResponse(
        String appId,
        long totalTransactions,
        Map<String, Long> countsByState,
        long waitingCount,
        long manualEscalationCount,
        long recoveredCompletedCount,
        long recoveredCompensatedCount,
        long runningCount,
        Instant timestamp
) {}

