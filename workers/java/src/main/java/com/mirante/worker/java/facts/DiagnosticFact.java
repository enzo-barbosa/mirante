package com.mirante.worker.java.facts;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record DiagnosticFact(
    String code,
    String severity,
    String message,
    String path,
    Integer startLine,
    Integer startCol,
    Integer endLine,
    Integer endCol,
    Map<String, Object> details) {}
