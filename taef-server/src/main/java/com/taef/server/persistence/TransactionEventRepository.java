package com.taef.server.persistence;

import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface TransactionEventRepository extends CrudRepository<TransactionEventEntity, Long> {

    List<TransactionEventEntity> findByTransactionIdOrderByOccurredAtAsc(UUID transactionId);
}
