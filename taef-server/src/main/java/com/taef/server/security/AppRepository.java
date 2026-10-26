package com.taef.server.security;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AppRepository extends JpaRepository<AppEntity, String> {
    Optional<AppEntity> findByAppId(String appId);
}
