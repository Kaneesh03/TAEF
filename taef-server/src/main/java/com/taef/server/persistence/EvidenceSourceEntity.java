package com.taef.server.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "evidence_sources")
public class EvidenceSourceEntity {

    @Id
    @Column(name = "source_id", length = 100, nullable = false)
    private String sourceId;

    @Column(name = "reliability_score", nullable = false)
    private double reliabilityScore;

    @Column(name = "last_updated", nullable = false)
    private Instant lastUpdated;

    public EvidenceSourceEntity() {
    }

    public EvidenceSourceEntity(String sourceId, double reliabilityScore, Instant lastUpdated) {
        this.sourceId = sourceId;
        this.reliabilityScore = reliabilityScore;
        this.lastUpdated = lastUpdated;
    }

    public String getSourceId() {
        return sourceId;
    }

    public void setSourceId(String sourceId) {
        this.sourceId = sourceId;
    }

    public double getReliabilityScore() {
        return reliabilityScore;
    }

    public void setReliabilityScore(double reliabilityScore) {
        this.reliabilityScore = reliabilityScore;
    }

    public Instant getLastUpdated() {
        return lastUpdated;
    }

    public void setLastUpdated(Instant lastUpdated) {
        this.lastUpdated = lastUpdated;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        EvidenceSourceEntity that = (EvidenceSourceEntity) o;
        return Objects.equals(sourceId, that.sourceId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sourceId);
    }
}
