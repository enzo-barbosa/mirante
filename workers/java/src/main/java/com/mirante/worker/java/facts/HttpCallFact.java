package com.mirante.worker.java.facts;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Java/Spring não emite chamadas HTTP de frontend; o tipo existe para o contrato facts v0. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HttpCallFact(
    String callerKey,
    String httpMethod,
    String url,
    String urlKind,
    String rawExpression,
    List<Evidence> evidence) {}
