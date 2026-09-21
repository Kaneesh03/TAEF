package com.taef.core.model;

import java.time.Instant;

public class Evidence {

    private final String sourceId;
    private final String transactionId;
    private final ReportedState reportedState;
    private final Instant timestamp;
    private final double sourceReliabilityAtCapture;

    public Evidence(
            String sourceId,
            String transactionId,
            ReportedState reportedState,
            Instant timestamp,
            double sourceReliabilityAtCapture) {
        this.sourceId = sourceId;
        this.transactionId = transactionId;
        this.reportedState = reportedState;
        this.timestamp = timestamp;
        this.sourceReliabilityAtCapture = sourceReliabilityAtCapture;
    }

    public String getSourceId() {
        return sourceId;
    }

    public String getTransactionId() {
        return transactionId;
    }

    public ReportedState getReportedState() {
        return reportedState;
    }

    public Instant getTimestamp() {
        return timestamp;
    }

    public double getSourceReliabilityAtCapture() {
        return sourceReliabilityAtCapture;
    }

    @Override
    public String toString() {
        return "Evidence{" +
                "sourceId='" + sourceId + '\'' +
                ", transactionId='" + transactionId + '\'' +
                ", reportedState=" + reportedState +
                ", timestamp=" + timestamp +
                ", sourceReliabilityAtCapture=" + sourceReliabilityAtCapture +
                '}';
    }
}
