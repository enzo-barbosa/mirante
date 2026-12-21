package com.mirante.worker.java.facts;

import java.util.List;

/** Raiz do artefato de fatos (contrato contracts/schemas/facts/v0/facts.schema.json). */
public record FactsArtifact(
    String factsVersion,
    String workerId,
    String workerVersion,
    String language,
    List<NodeFact> nodes,
    List<EdgeFact> edges,
    List<HttpCallFact> httpCalls,
    List<DiagnosticFact> diagnostics,
    CoverageFact coverage,
    RuleFacts ruleFacts) {

  public FactsArtifact(
      String factsVersion,
      String workerId,
      String workerVersion,
      String language,
      List<NodeFact> nodes,
      List<EdgeFact> edges,
      List<HttpCallFact> httpCalls,
      List<DiagnosticFact> diagnostics,
      CoverageFact coverage) {
    this(
        factsVersion,
        workerId,
        workerVersion,
        language,
        nodes,
        edges,
        httpCalls,
        diagnostics,
        coverage,
        RuleFacts.empty());
  }
}
