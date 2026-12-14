package com.taef.server.api.v1.dto;

import java.util.List;

/**
 * Paginated list response for transaction queries.
 */
public record TransactionListV1Response(
        List<TransactionItemV1Response> transactions,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext,
        boolean hasPrevious
) {}

