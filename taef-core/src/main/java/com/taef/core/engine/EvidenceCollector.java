package com.taef.core.engine;

import com.taef.core.model.Evidence;
import com.taef.core.spi.EvidenceSource;

import java.util.List;

public interface EvidenceCollector {

    void registerSource(EvidenceSource source);

    List<Evidence> collect(String transactionId);
}
