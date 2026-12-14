package com.taef.server.ecommerce.service;

import com.taef.client.TaefMiddlewareClient;
import com.taef.server.api.v1.dto.CreateTransactionV1Response;
import com.taef.server.api.v1.dto.ReportAmbiguousV1Response;
import com.taef.server.ecommerce.domain.OrderEntity;
import com.taef.server.ecommerce.domain.OrderStatus;
import com.taef.server.ecommerce.domain.ProductEntity;
import com.taef.server.ecommerce.dto.CheckoutRequest;
import com.taef.server.ecommerce.dto.CheckoutResponse;
import com.taef.server.ecommerce.repository.OrderRepository;
import com.taef.server.ecommerce.repository.ProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Reference application service demonstrating how an external business application integrates
 * with TAEF Distributed Transaction Recovery Middleware.
 *
 * <p>Architectural Boundaries:
 * <ul>
 *   <li>The business application owns its domain data (orders, products) in its own tables.</li>
 *   <li>TAEF coordinates distributed recovery across independent participants via standard APIs.</li>
 *   <li>When a downstream participant call (e.g. payment) times out, the application reports the
 *       ambiguous state to TAEF and delegates recovery orchestration to the middleware.</li>
 * </ul>
 */
@Service
public class CheckoutCoordinatorService {

    private static final Logger log = LoggerFactory.getLogger(CheckoutCoordinatorService.class);

    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final TaefMiddlewareClient taefClient;

    @Autowired
    public CheckoutCoordinatorService(
            OrderRepository orderRepository,
            ProductRepository productRepository,
            @Autowired(required = false) TaefMiddlewareClient taefClient) {
        this.orderRepository = Objects.requireNonNull(orderRepository, "orderRepository must not be null");
        this.productRepository = Objects.requireNonNull(productRepository, "productRepository must not be null");
        this.taefClient = taefClient;
    }

    /**
     * Executes the checkout workflow for a customer order.
     */
    @Transactional
    public CheckoutResponse processCheckout(CheckoutRequest request) {
        log.info("Processing checkout for product '{}' by customer '{}'", request.productId(), request.customerEmail());

        // Step 1: Validate product availability in business domain
        ProductEntity product = productRepository.findById(request.productId())
                .orElseGet(() -> new ProductEntity(
                        request.productId(),
                        "Sample Product " + request.productId(),
                        "Description",
                        BigDecimal.valueOf(49.99),
                        100,
                        Instant.now()
                ));

        BigDecimal totalAmount = product.getPrice().multiply(BigDecimal.valueOf(request.quantity()));
        String orderId = "ORD-" + UUID.randomUUID();

        // Step 2: Create initial order in PENDING status
        OrderEntity order = new OrderEntity(
                orderId,
                null,
                request.customerEmail(),
                totalAmount,
                OrderStatus.PENDING,
                Instant.now(),
                Instant.now()
        );
        orderRepository.save(order);

        // Step 3: Register distributed transaction with TAEF Middleware
        String transactionId;
        String taefState = "RUNNING";

        if (taefClient != null) {
            List<String> resourceLocks = List.of("stock:" + request.productId());
            List<String> participantIds = List.of("payment_gateway", "inventory_service", "order_service");

            CreateTransactionV1Response regResponse = taefClient.registerTransaction(
                    orderId, resourceLocks, participantIds
            );
            transactionId = regResponse.transactionId();
            taefState = regResponse.status() != null ? regResponse.status().name() : "RUNNING";
            order.setTransactionId(UUID.fromString(transactionId));
            orderRepository.save(order);
            log.info("Registered transaction {} with TAEF middleware for order {}", transactionId, orderId);
        } else {
            transactionId = UUID.randomUUID().toString();
            order.setTransactionId(UUID.fromString(transactionId));
            orderRepository.save(order);
        }

        // Step 4: Simulate participant interaction (e.g. Payment Gateway)
        boolean hasTimeoutFault = "TIMEOUT".equalsIgnoreCase(request.faultMode());

        if (hasTimeoutFault) {
            log.warn("Payment gateway connection timed out (HTTP 504) for order {} (tx={})", orderId, transactionId);

            // Step 5: Report ambiguous outcome to TAEF Middleware
            if (taefClient != null) {
                ReportAmbiguousV1Response ambiguousResponse = taefClient.reportAmbiguous(
                        transactionId,
                        "Payment gateway gateway timeout (HTTP 504)",
                        "payment_gateway"
                );
                taefState = ambiguousResponse.status() != null ? ambiguousResponse.status().name() : "IN_DOUBT";
                log.info("Reported ambiguous outcome to TAEF: state={}, recoveryScheduled={}",
                        taefState, ambiguousResponse.recoveryScheduled());
            } else {
                taefState = "IN_DOUBT";
            }

            return new CheckoutResponse(
                    orderId,
                    transactionId,
                    order.getStatus().name(),
                    taefState,
                    "Payment timed out; transaction reported to TAEF recovery middleware"
            );
        }

        // Step 6: Normal success flow
        order.setStatus(OrderStatus.COMPLETED);
        order.setUpdatedAt(Instant.now());
        orderRepository.save(order);

        return new CheckoutResponse(
                    orderId,
                    transactionId,
                    order.getStatus().name(),
                    taefState,
                    "Checkout completed successfully"
            );
    }
}

