package com.taef.server.ecommerce.service;

import com.taef.server.ecommerce.domain.ProductEntity;
import com.taef.server.ecommerce.dto.ProductDto;
import com.taef.server.ecommerce.repository.ProductRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ProductServiceTest {

    private List<ProductEntity> repositoryProducts;
    private Map<String, ProductEntity> productMap;
    private ProductRepository productRepository;
    private ProductService productService;

    @BeforeEach
    void setUp() {
        repositoryProducts = new ArrayList<>();
        productMap = new HashMap<>();

        productRepository = (ProductRepository) Proxy.newProxyInstance(
                ProductRepository.class.getClassLoader(),
                new Class<?>[]{ProductRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findAllByOrderByCreatedAtAsc" -> Collections.unmodifiableList(repositoryProducts);
                    case "findById" -> {
                        String id = (String) args[0];
                        yield Optional.ofNullable(productMap.get(id));
                    }
                    default -> null;
                }
        );

        productService = new ProductService(productRepository);
    }

    @Test
    @DisplayName("getAllProducts returns mapped DTOs when repository contains products")
    void getAllProducts_returnsMappedDtos() {
        ProductEntity p1 = new ProductEntity("PROD-1", "Keyboard", "Desc 1", new BigDecimal("89.99"), 10, Instant.now());
        ProductEntity p2 = new ProductEntity("PROD-2", "Mouse", "Desc 2", new BigDecimal("49.99"), 5, Instant.now());
        repositoryProducts.add(p1);
        repositoryProducts.add(p2);

        List<ProductDto> dtos = productService.getAllProducts();

        assertThat(dtos).hasSize(2);
        assertThat(dtos.get(0).productId()).isEqualTo("PROD-1");
        assertThat(dtos.get(0).name()).isEqualTo("Keyboard");
        assertThat(dtos.get(0).price()).isEqualByComparingTo("89.99");
        assertThat(dtos.get(0).stockQuantity()).isEqualTo(10);
        assertThat(dtos.get(1).productId()).isEqualTo("PROD-2");
    }

    @Test
    @DisplayName("getAllProducts returns empty list when repository is empty")
    void getAllProducts_empty_returnsEmptyList() {
        List<ProductDto> dtos = productService.getAllProducts();

        assertThat(dtos).isNotNull();
        assertThat(dtos).isEmpty();
    }

    @Test
    @DisplayName("getProductById returns mapped DTO when product exists")
    void getProductById_found() {
        ProductEntity p1 = new ProductEntity("PROD-1", "Keyboard", "Desc 1", new BigDecimal("89.99"), 10, Instant.now());
        productMap.put("PROD-1", p1);

        Optional<ProductDto> dto = productService.getProductById("PROD-1");

        assertThat(dto).isPresent();
        assertThat(dto.get().productId()).isEqualTo("PROD-1");
        assertThat(dto.get().name()).isEqualTo("Keyboard");
        assertThat(dto.get().price()).isEqualByComparingTo("89.99");
        assertThat(dto.get().stockQuantity()).isEqualTo(10);
    }

    @Test
    @DisplayName("getProductById returns empty optional when product does not exist")
    void getProductById_notFound() {
        Optional<ProductDto> dto = productService.getProductById("UNKNOWN");

        assertThat(dto).isEmpty();
    }
}
