package com.mirante.model;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModelEvidence(
    String id,
    String path,
    int startLine,
    int startCol,
    int endLine,
    int endCol,
    String sourceType,
    String producerType,
    String producerId,
    String producerVersion,
    String note) {}
