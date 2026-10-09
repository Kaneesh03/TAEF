package com.taef.server.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.Objects;

@Entity
@Table(name = "resources")
public class ResourceEntity {

    @Id
    @Column(name = "resource_id", length = 100, nullable = false)
    private String resourceId;

    @Column(name = "resource_type", length = 50, nullable = false)
    private String resourceType;

    @Column(name = "status", length = 20, nullable = false)
    private String status;

    public ResourceEntity() {
    }

    public ResourceEntity(String resourceId, String resourceType, String status) {
        this.resourceId = resourceId;
        this.resourceType = resourceType;
        this.status = status;
    }

    public String getResourceId() {
        return resourceId;
    }

    public void setResourceId(String resourceId) {
        this.resourceId = resourceId;
    }

    public String getResourceType() {
        return resourceType;
    }

    public void setResourceType(String resourceType) {
        this.resourceType = resourceType;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        ResourceEntity that = (ResourceEntity) o;
        return Objects.equals(resourceId, that.resourceId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(resourceId);
    }
}
