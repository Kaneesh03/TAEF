package com.taef.core.model;

import java.util.Map;

public class FusionResult {

    private final ReportedState decidedState;
    private final double confidence;
    private final Map<ReportedState, Double> scoresByState;

    public FusionResult(
            ReportedState decidedState,
            double confidence,
            Map<ReportedState, Double> scoresByState) {
        this.decidedState = decidedState;
        this.confidence = confidence;
        this.scoresByState = scoresByState;
    }

    public ReportedState getDecidedState() {
        return decidedState;
    }

    public double getConfidence() {
        return confidence;
    }

    public Map<ReportedState, Double> getScoresByState() {
        return scoresByState;
    }

    @Override
    public String toString() {
        return "FusionResult{" +
                "decidedState=" + decidedState +
                ", confidence=" + confidence +
                ", scoresByState=" + scoresByState +
                '}';
    }
}
