package com.mirante.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModelEdge(
    String key,
    String kind,
    String fromKey,
    String toKey,
    String discriminator,
    String derivation,
    String confidence,
    String heuristicId,
    String heuristicVersion,
    Map<String, Object> attributes,
    List<String> evidenceIds) {}
