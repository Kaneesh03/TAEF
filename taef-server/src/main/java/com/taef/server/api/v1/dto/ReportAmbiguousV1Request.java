package com.taef.server.api.v1.dto;

public record ReportAmbiguousV1Request(
        String participantId,
        String failureReason
) {}
