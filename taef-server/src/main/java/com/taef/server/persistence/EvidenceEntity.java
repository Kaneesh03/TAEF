package com.taef.server.persistence;

import com.taef.core.model.ReportedState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "evidence")
public class EvidenceEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "evidence_id")
    private Long evidenceId;

    @Column(name = "transaction_id", nullable = false)
    private UUID transactionId;

    @Column(name = "source_id", length = 100, nullable = false)
    private String sourceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reported_state", length = 20, nullable = false)
    private ReportedState reportedState;

    @Column(name = "reliability_at_capture", nullable = false)
    private double reliabilityAtCapture;

    @Column(name = "captured_at", nullable = false)
    private Instant capturedAt;

    @Column(name = "evidence_batch")
    private UUID evidenceBatch;

    public UUID getEvidenceBatch() { return evidenceBatch; }
    public void setEvidenceBatch(UUID batch) { evidenceBatch = batch; }

    public EvidenceEntity() {
    }

    public EvidenceEntity(UUID transactionId, String sourceId, ReportedState reportedState, double reliabilityAtCapture, Instant capturedAt) {
        this.transactionId = transactionId;
        this.sourceId = sourceId;
        this.reportedState = reportedState;
        this.reliabilityAtCapture = reliabilityAtCapture;
        this.capturedAt = capturedAt;
    }

    public Long getEvidenceId() {
        return evidenceId;
    }

    public void setEvidenceId(Long evidenceId) {
        this.evidenceId = evidenceId;
    }

    public UUID getTransactionId() {
        return transactionId;
    }

    public void setTransactionId(UUID transactionId) {
        this.transactionId = transactionId;
    }

    public String getSourceId() {
        return sourceId;
    }

    public void setSourceId(String sourceId) {
        this.sourceId = sourceId;
    }

    public ReportedState getReportedState() {
        return reportedState;
    }

    public void setReportedState(ReportedState reportedState) {
        this.reportedState = reportedState;
    }

    public double getReliabilityAtCapture() {
        return reliabilityAtCapture;
    }

    public void setReliabilityAtCapture(double reliabilityAtCapture) {
        this.reliabilityAtCapture = reliabilityAtCapture;
    }

    public Instant getCapturedAt() {
        return capturedAt;
    }

    public void setCapturedAt(Instant capturedAt) {
        this.capturedAt = capturedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        EvidenceEntity that = (EvidenceEntity) o;
        return Objects.equals(evidenceId, that.evidenceId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(evidenceId);
    }
}
