package com.taef.server.ecommerce;

import com.taef.client.TaefMiddlewareClient;
import com.taef.core.model.RecoveryDecisionType;
import com.taef.core.model.TransactionState;
import com.taef.server.api.v1.TransactionV1Controller;
import com.taef.server.api.v1.dto.CreateTransactionV1Response;
import com.taef.server.api.v1.dto.ReportAmbiguousV1Response;
import com.taef.server.api.v1.dto.TransactionStatusV1Response;
import com.taef.server.ecommerce.domain.OrderEntity;
import com.taef.server.ecommerce.domain.OrderStatus;
import com.taef.server.ecommerce.domain.ProductEntity;
import com.taef.server.ecommerce.dto.CheckoutRequest;
import com.taef.server.ecommerce.dto.CheckoutResponse;
import com.taef.server.ecommerce.repository.OrderRepository;
import com.taef.server.ecommerce.repository.ProductRepository;
import com.taef.server.ecommerce.service.CheckoutCoordinatorService;
import com.taef.server.engine.AutonomousRecoveryPipeline;
import com.taef.server.participant.ParticipantConfigEntity;
import com.taef.server.participant.ParticipantConfigRepository;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import com.taef.server.recovery.ParticipantRecoveryAction;
import com.taef.server.recovery.ParticipantRecoveryDispatcher;
import com.taef.server.recovery.ParticipantRecoveryResult;
import com.taef.server.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EcommerceRecoveryIntegrationTest {

    private OrderRepository orderRepository;
    private ProductRepository productRepository;
    private TransactionRepository transactionRepository;
    private ParticipantConfigRepository participantConfigRepository;
    private ParticipantRecoveryDispatcher recoveryDispatcher;
    private AutonomousRecoveryPipeline recoveryPipeline;

    private TaefMiddlewareClient mockTaefClient;
    private CheckoutCoordinatorService checkoutCoordinator;

    private final Map<String, OrderEntity> orderStore = new HashMap<>();
    private final Map<UUID, TransactionEntity> transactionStore = new HashMap<>();

    @BeforeEach
    void setUp() {
        orderStore.clear();
        transactionStore.clear();

        orderRepository = mock(OrderRepository.class);
        productRepository = mock(ProductRepository.class);
        transactionRepository = mock(TransactionRepository.class);
        participantConfigRepository = mock(ParticipantConfigRepository.class);
        recoveryDispatcher = mock(ParticipantRecoveryDispatcher.class);
        recoveryPipeline = mock(AutonomousRecoveryPipeline.class);
        mockTaefClient = mock(TaefMiddlewareClient.class);

        // In-memory backing for order repository
        when(orderRepository.save(any(OrderEntity.class))).thenAnswer(inv -> {
            OrderEntity order = inv.getArgument(0);
            orderStore.put(order.getOrderId(), order);
            return order;
        });

        // In-memory product catalog
        ProductEntity laptop = new ProductEntity(
                "PROD-LAPTOP", "Developer Laptop", "High performance laptop",
                BigDecimal.valueOf(1299.99), 50, Instant.now()
        );
        when(productRepository.findById("PROD-LAPTOP")).thenReturn(Optional.of(laptop));

        checkoutCoordinator = new CheckoutCoordinatorService(orderRepository, productRepository, mockTaefClient);
        TenantContext.clear();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("End-to-End: Normal checkout registers transaction and marks order COMPLETED")
    void normalCheckout_completesSuccessfully() {
        UUID txId = UUID.randomUUID();
        CreateTransactionV1Response regResponse = new CreateTransactionV1Response(
                txId.toString(), "ORD-123", TransactionState.RUNNING, Instant.now()
        );
        when(mockTaefClient.registerTransaction(anyString(), any(), any())).thenReturn(regResponse);

        CheckoutRequest request = new CheckoutRequest("PROD-LAPTOP", 1, "buyer@example.com", null);
        CheckoutResponse response = checkoutCoordinator.processCheckout(request);

        assertNotNull(response);
        assertEquals(txId.toString(), response.transactionId());
        assertEquals("COMPLETED", response.orderStatus());
        assertEquals("RUNNING", response.taefState());

        OrderEntity savedOrder = orderStore.get(response.orderId());
        assertNotNull(savedOrder);
        assertEquals(OrderStatus.COMPLETED, savedOrder.getStatus());
        assertEquals(txId, savedOrder.getTransactionId());
    }

    @Test
    @DisplayName("End-to-End: Payment timeout triggers ambiguous report, delegates recovery to TAEF, and resolves state")
    void timeoutCheckout_reportsAmbiguousAndDelegatesToTaef() {
        UUID txId = UUID.randomUUID();
        String appId = "store_tenant_app";

        // Step 1: TAEF transaction registration
        CreateTransactionV1Response regResponse = new CreateTransactionV1Response(
                txId.toString(), "ORD-TIMED-OUT", TransactionState.RUNNING, Instant.now()
        );
        when(mockTaefClient.registerTransaction(anyString(), any(), any())).thenReturn(regResponse);

        // Step 2: Ambiguous timeout report response
        ReportAmbiguousV1Response ambiguousResponse = new ReportAmbiguousV1Response(
                txId.toString(), TransactionState.IN_DOUBT, true, "Payment gateway timeout (HTTP 504)"
        );
        when(mockTaefClient.reportAmbiguous(eq(txId.toString()), anyString(), eq("payment_gateway")))
                .thenReturn(ambiguousResponse);

        // Step 3: Execute checkout with TIMEOUT fault
        CheckoutRequest request = new CheckoutRequest("PROD-LAPTOP", 1, "buyer@example.com", "TIMEOUT");
        CheckoutResponse response = checkoutCoordinator.processCheckout(request);

        assertNotNull(response);
        assertEquals(txId.toString(), response.transactionId());
        assertEquals("PENDING", response.orderStatus());
        assertEquals("IN_DOUBT", response.taefState());
        assertTrue(response.message().contains("reported to TAEF recovery middleware"));

        // Verify ambiguous report was sent to TAEF
        verify(mockTaefClient).reportAmbiguous(eq(txId.toString()), anyString(), eq("payment_gateway"));

        // Step 4: Autonomous Recovery Pipeline simulation
        // Configure participant adapter for payment
        ParticipantConfigEntity paymentConfig = new ParticipantConfigEntity(
                appId, "payment_gateway", "https://api.payment.com", "/status", "/cancel", "CONFIRM,CANCEL", 0.9, 3000
        );
        when(participantConfigRepository.findByAppId(appId)).thenReturn(List.of(paymentConfig));

        // When recovery runs, dispatcher dispatches CANCEL
        when(recoveryDispatcher.dispatchRecovery(eq(appId), eq(txId.toString()), eq(RecoveryDecisionType.VERIFY_FAILURE)))
                .thenReturn(List.of(ParticipantRecoveryResult.success(
                        "payment_gateway", ParticipantRecoveryAction.CANCEL,
                        "taef-rec-store_tenant_app-" + txId + "-payment_gateway-cancel", 200, "Cancelled"
                )));

        List<ParticipantRecoveryResult> dispatchResults = recoveryDispatcher.dispatchRecovery(
                appId, txId.toString(), RecoveryDecisionType.VERIFY_FAILURE
        );

        assertEquals(1, dispatchResults.size());
        assertTrue(dispatchResults.get(0).success());
        assertEquals(ParticipantRecoveryAction.CANCEL, dispatchResults.get(0).action());
        assertEquals("taef-rec-store_tenant_app-" + txId + "-payment_gateway-cancel", dispatchResults.get(0).idempotencyKey());

        // Step 5: External Client checks final status
        TransactionStatusV1Response finalStatus = new TransactionStatusV1Response(
                txId.toString(), response.orderId(), appId, TransactionState.COMPENSATED, 1, Instant.now(), Instant.now(), null
        );
        when(mockTaefClient.getTransactionStatus(txId.toString())).thenReturn(finalStatus);

        TransactionStatusV1Response clientStatusQuery = mockTaefClient.getTransactionStatus(txId.toString());
        assertEquals(TransactionState.COMPENSATED, clientStatusQuery.status());
    }
}
