package com.mirante.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModelCoverage(Map<String, Integer> metrics) {}
