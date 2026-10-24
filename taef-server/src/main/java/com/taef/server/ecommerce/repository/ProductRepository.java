package com.taef.server.ecommerce.repository;

import com.taef.server.ecommerce.domain.ProductEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ProductRepository extends JpaRepository<ProductEntity, String> {

    List<ProductEntity> findAllByOrderByCreatedAtAsc();
}
