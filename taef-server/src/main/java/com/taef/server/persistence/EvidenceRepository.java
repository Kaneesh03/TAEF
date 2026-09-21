package com.taef.server.persistence;

import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface EvidenceRepository extends CrudRepository<EvidenceEntity, Long> {

    List<EvidenceEntity> findByTransactionIdOrderByCapturedAtAsc(UUID transactionId);
}
