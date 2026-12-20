package com.mirante.worker.java.facts;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

/** Métricas inteiras de cobertura calculadas pelo worker (nunca digitadas à mão). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CoverageFact(Map<String, Integer> metrics) {}
