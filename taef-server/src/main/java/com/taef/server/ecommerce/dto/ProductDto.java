package com.taef.server.ecommerce.dto;

import com.taef.server.ecommerce.domain.ProductEntity;

import java.math.BigDecimal;

public record ProductDto(
        String productId,
        String name,
        String description,
        BigDecimal price,
        int stockQuantity
) {
    public static ProductDto fromEntity(ProductEntity entity) {
        if (entity == null) {
            return null;
        }
        return new ProductDto(
                entity.getProductId(),
                entity.getName(),
                entity.getDescription(),
                entity.getPrice(),
                entity.getStockQuantity()
        );
    }
}
