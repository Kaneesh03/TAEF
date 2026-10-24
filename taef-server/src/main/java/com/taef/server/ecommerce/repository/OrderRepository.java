package com.taef.server.ecommerce.repository;

import com.taef.server.ecommerce.domain.OrderEntity;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface OrderRepository extends JpaRepository<OrderEntity, String> {

    @EntityGraph(attributePaths = {"items"})
    Optional<OrderEntity> findByTransactionId(UUID transactionId);
}
