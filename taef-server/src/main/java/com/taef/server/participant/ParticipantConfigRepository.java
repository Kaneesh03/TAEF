package com.taef.server.participant;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ParticipantConfigRepository extends JpaRepository<ParticipantConfigEntity, Long> {

    List<ParticipantConfigEntity> findByAppId(String appId);

    Optional<ParticipantConfigEntity> findByAppIdAndParticipantId(String appId, String participantId);

    boolean existsByAppIdAndParticipantId(String appId, String participantId);

    void deleteByAppIdAndParticipantId(String appId, String participantId);
}
