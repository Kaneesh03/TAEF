package com.taef.server.api.v1.dto;

import java.util.List;

public record CreateTransactionV1Request(
        String externalReferenceId,
        List<String> resourceLocks,
        List<String> participantIds
) {}
