package com.taef.server.ecommerce.service;

import com.taef.server.ecommerce.dto.ProductDto;
import com.taef.server.ecommerce.repository.ProductRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
@Transactional(readOnly = true)
public class ProductService {

    private final ProductRepository productRepository;

    public ProductService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    public List<ProductDto> getAllProducts() {
        return productRepository.findAllByOrderByCreatedAtAsc()
                .stream()
                .map(ProductDto::fromEntity)
                .toList();
    }

    public Optional<ProductDto> getProductById(String productId) {
        return productRepository.findById(productId)
                .map(ProductDto::fromEntity);
    }
}
