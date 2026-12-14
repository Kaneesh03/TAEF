package com.taef.server.api.v1.dto;

import java.time.Instant;
import java.util.List;

public record DashboardLoginResponse(
        String token,
        String principal,
        String role,
        List<String> authorizedAppIds,
        Instant expiresAt
) {}

