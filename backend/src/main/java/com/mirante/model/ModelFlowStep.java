package com.mirante.model;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ModelFlowStep(
    String stepKey,
    String parentStepKey,
    String nodeKey,
    String viaEdgeKey,
    int depth,
    int branchIndex,
    boolean isPrimary,
    String cycleTargetStepKey) {}
