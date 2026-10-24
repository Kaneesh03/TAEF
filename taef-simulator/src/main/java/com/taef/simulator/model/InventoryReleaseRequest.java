package com.taef.simulator.model;

import java.util.List;

public record InventoryReleaseRequest(
        String transactionId,
        List<InventoryItem> items
) {
}
