package com.mirante.correlation;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Validação estrutural e referencial do artefato facts v0 antes da correlação. */
public final class FactsValidator {

  private static final Set<String> NODE_KINDS =
      Set.of(
          "module",
          "type",
          "function",
          "ui_component",
          "endpoint",
          "table",
          "external_service",
          "unresolved");
  private static final Set<String> EDGE_KINDS =
      Set.of(
          "depends_on",
          "extends",
          "implements",
          "calls",
          "handled_by",
          "reads",
          "writes",
          "maps_to",
          "calls_external",
          "renders");
  private static final Set<String> DERIVATIONS = Set.of("direct", "resolved", "inferred");
  private static final Set<String> CONFIDENCES = Set.of("high", "medium", "low");
  private static final Set<String> SOURCE_TYPES = Set.of("code", "config", "migration", "manifest");
  private static final Set<String> SEVERITIES = Set.of("info", "warning", "error");
  private static final Set<String> HTTP_METHODS =
      Set.of("GET", "POST", "PUT", "DELETE", "PATCH", "REQUEST");
  private static final Set<String> URL_KINDS = Set.of("literal", "template", "dynamic");
  private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]+$");

  private FactsValidator() {}

  public static void validate(FactsArtifact facts) {
    if (facts == null) throw error("artefato facts ausente");
    if (!"v0".equals(facts.factsVersion())) throw error("factsVersion deve ser v0");
    requireText(facts.workerId(), "workerId");
    requireText(facts.workerVersion(), "workerVersion");
    if (!"java".equals(facts.language()) && !"typescript".equals(facts.language())) {
      throw error("language inválida");
    }
    if (facts.nodes() == null) throw error("nodes ausente");
    if (facts.edges() == null) throw error("edges ausente");
    if (facts.httpCalls() == null) throw error("httpCalls ausente");
    if (facts.diagnostics() == null) throw error("diagnostics ausente");
    if ("java".equals(facts.language()) && !facts.httpCalls().isEmpty()) {
      throw error("httpCalls inesperado em fatos Java");
    }

    Set<String> nodeKeys = new HashSet<>();
    for (FactsArtifact.Node node : facts.nodes()) {
      validateNode(node);
      if (!nodeKeys.add(node.key())) throw error("chave de nó duplicada");
    }
    for (FactsArtifact.Node node : facts.nodes()) {
      if (node.parentKey() != null && !nodeKeys.contains(node.parentKey())) {
        throw error("parentKey referencia nó inexistente");
      }
    }

    Set<String> edgeKeys = new HashSet<>();
    Set<String> semanticEdges = new HashSet<>();
    for (FactsArtifact.Edge edge : facts.edges()) {
      validateEdge(edge);
      if (!nodeKeys.contains(edge.fromKey()) || !nodeKeys.contains(edge.toKey())) {
        throw error("relação referencia nó inexistente");
      }
      if (!edgeKeys.add(edge.key())) throw error("chave de relação duplicada");
      String semantic =
          edge.fromKey()
              + "|"
              + edge.toKey()
              + "|"
              + edge.kind()
              + "|"
              + edge.discriminator();
      if (!semanticEdges.add(semantic)) throw error("relação semântica duplicada");
    }

    for (FactsArtifact.HttpCall httpCall : facts.httpCalls()) {
      validateHttpCall(httpCall, nodeKeys);
    }

    for (FactsArtifact.Diagnostic diagnostic : facts.diagnostics()) {
      validateDiagnostic(diagnostic);
    }
    if (facts.coverage() != null) {
      if (facts.coverage().metrics() == null) throw error("coverage.metrics ausente");
      for (Map.Entry<String, Integer> entry : facts.coverage().metrics().entrySet()) {
        if (entry.getKey() == null || entry.getKey().isBlank()) {
          throw error("métrica de cobertura sem nome");
        }
        if (entry.getValue() == null || entry.getValue() < 0) {
          throw error("métrica de cobertura inválida");
        }
      }
    }
  }

  private static void validateNode(FactsArtifact.Node node) {
    if (node == null) throw error("nó nulo");
    requireKey(node.key());
    if (!NODE_KINDS.contains(node.kind())) throw error("kind de nó inválido");
    requireText(node.name(), "name");
    if (!DERIVATIONS.contains(node.derivation())) throw error("derivation de nó inválida");
    if (node.confidence() != null && !CONFIDENCES.contains(node.confidence())) {
      throw error("confidence de nó inválida");
    }
    validateEvidence(node.evidence());
  }

  private static void validateEdge(FactsArtifact.Edge edge) {
    if (edge == null) throw error("relação nula");
    requireKey(edge.key());
    if (!EDGE_KINDS.contains(edge.kind())) throw error("kind de relação inválido");
    requireKey(edge.fromKey());
    requireKey(edge.toKey());
    if (edge.discriminator() == null) throw error("discriminator ausente");
    if (!DERIVATIONS.contains(edge.derivation())) throw error("derivation de relação inválida");
    if (edge.confidence() != null && !CONFIDENCES.contains(edge.confidence())) {
      throw error("confidence de relação inválida");
    }
    if ("inferred".equals(edge.derivation())) {
      if (edge.confidence() == null
          || edge.heuristicId() == null
          || edge.heuristicId().isBlank()
          || edge.heuristicVersion() == null
          || edge.heuristicVersion().isBlank()) {
        throw error("relação inferred exige confidence/heuristicId/heuristicVersion");
      }
    }
    validateEvidence(edge.evidence());
  }

  private static void validateHttpCall(FactsArtifact.HttpCall httpCall, Set<String> nodeKeys) {
    if (httpCall == null) throw error("chamada HTTP nula");
    requireKey(httpCall.callerKey());
    if (!nodeKeys.contains(httpCall.callerKey())) {
      throw error("callerKey de httpCall referencia nó inexistente");
    }
    if (httpCall.httpMethod() == null || !HTTP_METHODS.contains(httpCall.httpMethod())) {
      throw error("httpMethod inválido");
    }
    if (httpCall.url() == null || httpCall.url().isBlank()) throw error("url de httpCall ausente");
    if (httpCall.urlKind() == null || !URL_KINDS.contains(httpCall.urlKind())) {
      throw error("urlKind inválido");
    }
    validateEvidence(httpCall.evidence());
  }

  private static void validateDiagnostic(FactsArtifact.Diagnostic diagnostic) {
    if (diagnostic == null) throw error("diagnóstico nulo");
    if (diagnostic.code() == null || !CODE.matcher(diagnostic.code()).matches()) {
      throw error("code de diagnóstico inválido");
    }
    if (!SEVERITIES.contains(diagnostic.severity())) throw error("severity de diagnóstico inválida");
    requireText(diagnostic.message(), "message");
    if (diagnostic.path() != null) validatePath(diagnostic.path());
    validateOptionalPosition(diagnostic.startLine());
    validateOptionalPosition(diagnostic.startCol());
    validateOptionalPosition(diagnostic.endLine());
    validateOptionalPosition(diagnostic.endCol());
  }

  private static void validateEvidence(List<FactsArtifact.Evidence> evidence) {
    if (evidence == null || evidence.isEmpty()) throw error("evidência ausente");
    for (FactsArtifact.Evidence item : evidence) {
      if (item == null) throw error("evidência nula");
      validatePath(item.path());
      if (item.startLine() == null || item.startLine() < 1) throw error("startLine inválido");
      if (item.startCol() == null || item.startCol() < 1) throw error("startCol inválido");
      if (item.endLine() == null || item.endLine() < 1) throw error("endLine inválido");
      if (item.endCol() == null || item.endCol() < 1) throw error("endCol inválido");
      if (item.endLine() < item.startLine()) throw error("span de evidência invertido");
      if (!SOURCE_TYPES.contains(item.sourceType())) throw error("sourceType inválido");
    }
  }

  private static void validatePath(String path) {
    if (path == null || path.isBlank() || path.startsWith("/") || path.contains("\\")) {
      throw error("path de evidência inválido");
    }
    for (String segment : path.split("/")) {
      if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
        throw error("path de evidência inválido");
      }
    }
  }

  private static void validateOptionalPosition(Integer value) {
    if (value != null && value < 1) throw error("posição inválida");
  }

  private static void requireKey(String key) {
    if (key == null || key.isBlank() || key.length() > 512) throw error("chave inválida");
  }

  private static void requireText(String value, String field) {
    if (value == null || value.isBlank()) throw error(field + " ausente");
  }

  private static FactsValidationException error(String message) {
    return new FactsValidationException(message);
  }
}
