package com.mirante.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModelNode(
    String key,
    String kind,
    String name,
    String qualifiedName,
    String language,
    String moduleKey,
    String parentKey,
    String layer,
    String derivation,
    String confidence,
    List<String> evidenceIds,
    Map<String, Object> metadata) {}
