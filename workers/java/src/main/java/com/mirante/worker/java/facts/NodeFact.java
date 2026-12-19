package com.mirante.worker.java.facts;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record NodeFact(
    String key,
    String kind,
    String name,
    String qualifiedName,
    String language,
    String moduleKey,
    String parentKey,
    String derivation,
    String confidence,
    Map<String, Object> metadata,
    List<Evidence> evidence) {}
