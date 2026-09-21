package com.taef.core.engine;

import com.taef.core.model.Evidence;
import com.taef.core.model.FusionResult;

import java.util.List;

public interface FusionEngine {

    FusionResult fuse(List<Evidence> evidenceList);
}
