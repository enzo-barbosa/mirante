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
    Coverage coverage,
    RuleFacts ruleFacts) {

  public FactsArtifact(
      String factsVersion,
      String workerId,
      String workerVersion,
      String language,
      List<Node> nodes,
      List<Edge> edges,
      List<HttpCall> httpCalls,
      List<Diagnostic> diagnostics,
      Coverage coverage) {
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
        null);
  }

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

  public record RuleFacts(
      List<FunctionRule> functions,
      List<LoopRule> loops,
      List<CallSiteRule> callSites,
      List<AssociationRule> associations,
      List<AssociationAccessRule> associationAccesses,
      List<RepositoryQueryRule> repositoryQueries,
      List<ConfigRule> config) {}

  public record FunctionRule(
      String functionKey,
      String returnType,
      Boolean returnsCollection,
      Boolean transactional,
      Boolean readOnly,
      Boolean async) {}

  public record LoopRule(
      String id,
      String functionKey,
      String kind,
      Boolean iteratesCollection,
      Evidence evidence) {}

  public record CallSiteRule(
      String callerKey,
      String targetKey,
      String edgeKind,
      String derivation,
      String confidence,
      String heuristicId,
      String heuristicVersion,
      Integer order,
      Boolean standalone,
      String blockId,
      Integer statementIndex,
      List<String> assignedSymbols,
      List<String> usedSymbols,
      List<String> loopIds,
      Evidence evidence) {}

  public record AssociationRule(
      String ownerTypeKey,
      String ownerType,
      String fieldName,
      String targetType,
      String relation,
      String fetch,
      Boolean fetchExplicit,
      Evidence evidence) {}

  public record AssociationAccessRule(
      String functionKey,
      String ownerTypeKey,
      String associationName,
      String fetch,
      List<String> loopIds,
      Evidence evidence) {}

  public record RepositoryQueryRule(
      String functionKey,
      List<String> paginationKinds,
      Boolean joinFetch,
      Boolean entityGraph,
      Evidence evidence) {}

  public record ConfigRule(String key, String value, Evidence evidence) {}
}
