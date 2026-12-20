package com.mirante.correlation;

import java.util.List;
import java.util.Map;

/** DTO de leitura do contrato facts v0 (contracts/schemas/facts/v0/facts.schema.json). */
public record FactsArtifact(
    String factsVersion,
    String workerId,
    String workerVersion,
    String language,
    List<Node> nodes,
    List<Edge> edges,
    List<HttpCall> httpCalls,
    List<Diagnostic> diagnostics,
    Coverage coverage) {

  public record Node(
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

  public record Edge(
      String key,
      String kind,
      String fromKey,
      String toKey,
      String discriminator,
      String derivation,
      String confidence,
      String heuristicId,
      String heuristicVersion,
      Map<String, Object> attributes,
      List<Evidence> evidence) {}

  public record HttpCall(
      String callerKey,
      String httpMethod,
      String url,
      String urlKind,
      String rawExpression,
      List<Evidence> evidence) {}

  public record Evidence(
      String path,
      Integer startLine,
      Integer startCol,
      Integer endLine,
      Integer endCol,
      String sourceType,
      String note) {}

  public record Diagnostic(
      String code,
      String severity,
      String message,
      String path,
      Integer startLine,
      Integer startCol,
      Integer endLine,
      Integer endCol,
      Map<String, Object> details) {}

  public record Coverage(Map<String, Integer> metrics) {}
}
