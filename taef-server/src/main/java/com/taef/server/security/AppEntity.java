package com.taef.server.security;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "apps")
public class AppEntity {

    @Id
    @Column(name = "app_id", nullable = false, length = 50)
    private String appId;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "owner_email", nullable = false, length = 255)
    private String ownerEmail;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public AppEntity() {
    }

    public AppEntity(String appId, String name, String ownerEmail) {
        this(appId, name, ownerEmail, Instant.now());
    }

    public AppEntity(String appId, String name, String ownerEmail, Instant createdAt) {
        this.appId = appId;
        this.name = name;
        this.ownerEmail = ownerEmail;
        this.createdAt = createdAt != null ? createdAt : Instant.now();
    }

    public String getAppId() {
        return appId;
    }

    public void setAppId(String appId) {
        this.appId = appId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getOwnerEmail() {
        return ownerEmail;
    }

    public void setOwnerEmail(String ownerEmail) {
        this.ownerEmail = ownerEmail;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        AppEntity appEntity = (AppEntity) o;
        return Objects.equals(appId, appEntity.appId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(appId);
    }
}
