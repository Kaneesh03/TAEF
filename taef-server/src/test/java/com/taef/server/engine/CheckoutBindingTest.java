package com.taef.server.engine;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CheckoutBindingTest {
    @Test
    void dynamicRolesAreTenantScopedAndMatchExactIds() {
        var ids = List.of("payment_gateway", "payment_backup", "ORDER", "inventory_service");
        assertEquals("a:payment_gateway", TransactionCoordinatorImpl.authority("a", ids, "PAYMENT", "payment_gateway"));
        assertEquals("b:ORDER", TransactionCoordinatorImpl.authority("b", ids, "ORDER", "order_service"));
        assertEquals("ORDER", TransactionCoordinatorImpl.authority("a", List.of(), "ORDER", "order_service"));
    }

    @Test
    void missingOrAmbiguousDynamicRoleFailsClosed() {
        for (var ids : List.of(List.of("payment_backup"), List.of("PAYMENT", "payment_gateway"))) {
            assertThrows(IllegalTransactionStateException.class,
                    () -> TransactionCoordinatorImpl.authority("a", ids, "PAYMENT", "payment_gateway"));
        }
    }
}
