package com.mirante.worker.java.facts;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record Evidence(
    String path,
    int startLine,
    int startCol,
    int endLine,
    int endCol,
    String sourceType,
    String note) {}
