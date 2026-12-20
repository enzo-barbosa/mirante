package com.mirante.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModelDiagnostic(
    String code,
    String severity,
    String message,
    String producerId,
    String producerVersion,
    String path,
    Integer startLine,
    Integer startCol,
    Integer endLine,
    Integer endCol,
    Map<String, Object> details) {}
