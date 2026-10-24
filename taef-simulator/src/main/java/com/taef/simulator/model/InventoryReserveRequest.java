package com.taef.simulator.model;

import java.util.List;

public record InventoryReserveRequest(
        String transactionId,
        List<InventoryItem> items,
        String faultMode
) {
}
