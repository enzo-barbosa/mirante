package com.mirante.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModelFlow(
    String key,
    String entryNodeKey,
    String scope,
    String builderVersion,
    boolean truncated,
    List<ModelFlowStep> steps) {}
