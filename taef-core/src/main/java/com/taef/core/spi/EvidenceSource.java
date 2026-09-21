package com.taef.core.spi;

import com.taef.core.model.Evidence;

public interface EvidenceSource {

    String getSourceId();

    double getReliabilityScore();

    void updateReliability(boolean wasCorrect);

    Evidence query(String transactionId);
}
