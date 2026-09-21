package com.taef.server.persistence;

import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface EvidenceSourceRepository extends CrudRepository<EvidenceSourceEntity, String> {
}
