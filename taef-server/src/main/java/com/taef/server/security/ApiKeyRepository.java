package com.taef.server.security;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ApiKeyRepository extends JpaRepository<ApiKeyEntity, Long> {

    Optional<ApiKeyEntity> findByKeyHash(String keyHash);

    List<ApiKeyEntity> findByAppId(String appId);

    List<ApiKeyEntity> findByAppIdAndStatus(String appId, ApiKeyStatus status);

    @Modifying
    @Query("UPDATE ApiKeyEntity k SET k.status = :newStatus WHERE k.appId = :appId AND k.status = :targetStatus")
    int updateStatusForApp(@Param("appId") String appId,
                           @Param("targetStatus") ApiKeyStatus targetStatus,
                           @Param("newStatus") ApiKeyStatus newStatus);
}
