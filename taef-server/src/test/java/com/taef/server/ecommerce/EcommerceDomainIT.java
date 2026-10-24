package com.taef.server.ecommerce;

import com.taef.core.model.TransactionState;
import com.taef.server.ecommerce.domain.OrderEntity;
import com.taef.server.ecommerce.domain.OrderItemEntity;
import com.taef.server.ecommerce.domain.OrderStatus;
import com.taef.server.ecommerce.domain.ProductEntity;
import com.taef.server.ecommerce.dto.ProductDto;
import com.taef.server.ecommerce.repository.OrderRepository;
import com.taef.server.ecommerce.repository.ProductRepository;
import com.taef.server.persistence.ResourceEntity;
import com.taef.server.persistence.ResourceRepository;
import com.taef.server.persistence.TransactionEntity;
import com.taef.server.persistence.TransactionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class EcommerceDomainIT {

    static {
        System.setProperty("user.timezone", "UTC");
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
    }

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("taef.recovery.worker.enabled", () -> "false");
    }

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private ResourceRepository resourceRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TestRestTemplate testRestTemplate;

    @Test
    @DisplayName("Flyway V3 migration seeds 4 initial products and corresponding TAEF recovery lock resources")
    void testFlywayV3_seedsProductsAndResources() {
        List<ProductEntity> products = productRepository.findAll();
        assertThat(products).hasSize(4);

        Optional<ProductEntity> keyboardOpt = productRepository.findById("PROD-KEYBOARD");
        assertThat(keyboardOpt).isPresent();
        ProductEntity keyboard = keyboardOpt.get();
        assertThat(keyboard.getName()).isEqualTo("Mechanical Gaming Keyboard");
        assertThat(keyboard.getPrice()).isEqualByComparingTo("89.99");
        assertThat(keyboard.getStockQuantity()).isEqualTo(10);

        // Verify corresponding TAEF resource rows for recovery lock tracking
        Optional<ResourceEntity> keyboardResourceOpt = resourceRepository.findById("PRODUCT_PROD-KEYBOARD");
        assertThat(keyboardResourceOpt).isPresent();
        ResourceEntity keyboardResource = keyboardResourceOpt.get();
        assertThat(keyboardResource.getResourceType()).isEqualTo("INVENTORY");
        assertThat(keyboardResource.getStatus()).isEqualTo("AVAILABLE");

        Optional<ResourceEntity> mouseResourceOpt = resourceRepository.findById("PRODUCT_PROD-MOUSE");
        assertThat(mouseResourceOpt).isPresent();
        assertThat(mouseResourceOpt.get().getStatus()).isEqualTo("AVAILABLE");
    }

    @Test
    @DisplayName("OrderEntity with cascaded OrderItemEntity records persists and retrieves by transactionId")
    void testOrderPersistenceAndRetrievalByTransactionId() {
        UUID txId = UUID.randomUUID();
        Instant now = Instant.now();

        // Transaction prerequisite for foreign key constraint
        TransactionEntity tx = new TransactionEntity(txId, "ORDER-TEST-100", TransactionState.RUNNING, now, now);
        transactionRepository.save(tx);

        OrderEntity order = new OrderEntity(
                "ORDER-TEST-100",
                txId,
                "customer@example.com",
                new BigDecimal("139.98"),
                OrderStatus.PENDING,
                now,
                now
        );

        order.addItem(new OrderItemEntity(null, "PROD-KEYBOARD", 1, new BigDecimal("89.99")));
        order.addItem(new OrderItemEntity(null, "PROD-MOUSE", 1, new BigDecimal("49.99")));

        orderRepository.save(order);

        Optional<OrderEntity> retrievedOpt = orderRepository.findByTransactionId(txId);
        assertThat(retrievedOpt).isPresent();
        OrderEntity retrieved = retrievedOpt.get();
        assertThat(retrieved.getOrderId()).isEqualTo("ORDER-TEST-100");
        assertThat(retrieved.getCustomerEmail()).isEqualTo("customer@example.com");
        assertThat(retrieved.getTotalAmount()).isEqualByComparingTo("139.98");
        assertThat(retrieved.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(retrieved.getItems()).hasSize(2);
        assertThat(retrieved.getItems())
                .extracting(OrderItemEntity::getProductId)
                .containsExactlyInAnyOrder("PROD-KEYBOARD", "PROD-MOUSE");
    }

    @Test
    @DisplayName("GET /api/products returns 200 OK with seeded product catalog")
    void testProductCatalogRestEndpoint() {
        ResponseEntity<ProductDto[]> response = testRestTemplate.getForEntity("/api/products", ProductDto[].class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().length).isGreaterThanOrEqualTo(4);

        List<String> productIds = List.of(response.getBody())
                .stream()
                .map(ProductDto::productId)
                .toList();

        assertThat(productIds).contains("PROD-KEYBOARD", "PROD-MOUSE", "PROD-HEADPHONES", "PROD-MONITOR");
    }

    @Test
    @DisplayName("GET /api/products/{id} returns 200 OK with correct product details")
    void testProductCatalogById_returnsProduct() {
        ResponseEntity<ProductDto> response = testRestTemplate.getForEntity("/api/products/PROD-KEYBOARD", ProductDto.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().productId()).isEqualTo("PROD-KEYBOARD");
        assertThat(response.getBody().name()).isEqualTo("Mechanical Gaming Keyboard");
        assertThat(response.getBody().price()).isEqualByComparingTo("89.99");
        assertThat(response.getBody().stockQuantity()).isEqualTo(10);
    }

    @Test
    @DisplayName("GET /api/products/{id} returns 404 NOT FOUND for nonexistent product")
    void testProductCatalogById_notFound() {
        ResponseEntity<String> response = testRestTemplate.getForEntity("/api/products/NONEXISTENT", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
