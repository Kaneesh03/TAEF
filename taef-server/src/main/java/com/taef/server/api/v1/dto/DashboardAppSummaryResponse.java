package com.taef.server.api.v1.dto;

import java.time.Instant;

public record DashboardAppSummaryResponse(
        String appId,
        String name,
        String ownerEmail,
        Instant createdAt,
        long totalTransactions,
        int activeParticipantsCount
) {}

