package com.mirante.correlation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class FactsValidatorTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final FactsArtifact valid = load();

  @Test
  void acceptsValidFixture() {
    FactsValidator.validate(valid);
    assertThat(valid.nodes()).isNotEmpty();
  }

  @Test
  void acceptsTypescriptFixtureAndRejectsInvalidHttpCalls() throws Exception {
    FactsArtifact ts = load("frontend-fixture.json");
    FactsValidator.validate(ts);
    assertThat(ts.httpCalls()).hasSize(5);

    FactsArtifact.HttpCall first = ts.httpCalls().get(0);
    assertInvalid(
        withHttpCalls(
            ts,
            List.of(
                new FactsArtifact.HttpCall(
                    "function:ts:missing#call",
                    first.httpMethod(),
                    first.url(),
                    first.urlKind(),
                    first.rawExpression(),
                    first.evidence()))));
    assertInvalid(
        withHttpCalls(
            ts,
            List.of(
                new FactsArtifact.HttpCall(
                    first.callerKey(),
                    "TRACE",
                    first.url(),
                    first.urlKind(),
                    first.rawExpression(),
                    first.evidence()))));
    assertInvalid(
        withHttpCalls(
            ts,
            List.of(
                new FactsArtifact.HttpCall(
                    first.callerKey(),
                    first.httpMethod(),
                    " ",
                    first.urlKind(),
                    first.rawExpression(),
                    first.evidence()))));
    assertInvalid(
        withHttpCalls(
            ts,
            List.of(
                new FactsArtifact.HttpCall(
                    first.callerKey(),
                    first.httpMethod(),
                    first.url(),
                    "regex",
                    first.rawExpression(),
                    first.evidence()))));
    assertInvalid(
        withHttpCalls(
            ts,
            List.of(
                new FactsArtifact.HttpCall(
                    first.callerKey(),
                    first.httpMethod(),
                    first.url(),
                    first.urlKind(),
                    first.rawExpression(),
                    List.of()))));
  }

  @Test
  void rejectsInvalidVersionLanguageHttpCallsAndCoverage() {
    assertInvalid(new FactsArtifact("v1", valid.workerId(), valid.workerVersion(), valid.language(), valid.nodes(), valid.edges(), valid.httpCalls(), valid.diagnostics(), valid.coverage()));
    assertInvalid(new FactsArtifact("v0", valid.workerId(), valid.workerVersion(), "python", valid.nodes(), valid.edges(), valid.httpCalls(), valid.diagnostics(), valid.coverage()));
    assertInvalid(new FactsArtifact("v0", valid.workerId(), valid.workerVersion(), "java", valid.nodes(), valid.edges(), List.of(new FactsArtifact.HttpCall("caller", "GET", "/x", "literal", null, valid.nodes().get(0).evidence())), valid.diagnostics(), valid.coverage()));
    assertInvalid(new FactsArtifact("v0", valid.workerId(), valid.workerVersion(), "java", valid.nodes(), valid.edges(), valid.httpCalls(), valid.diagnostics(), new FactsArtifact.Coverage(Map.of("call_sites", -1))));
    assertInvalid(new FactsArtifact("v0", valid.workerId(), valid.workerVersion(), "java", valid.nodes(), valid.edges(), valid.httpCalls(), valid.diagnostics(), new FactsArtifact.Coverage(null)));
  }

  @Test
  void rejectsInvalidNodesAndReferences() {
    List<FactsArtifact.Node> duplicated = new ArrayList<>(valid.nodes());
    duplicated.add(valid.nodes().get(0));
    assertInvalid(withNodes(duplicated));

    FactsArtifact.Node first = valid.nodes().get(0);
    FactsArtifact.Node badKind =
        new FactsArtifact.Node(first.key(), "bogus", first.name(), first.qualifiedName(), first.language(), first.moduleKey(), first.parentKey(), first.derivation(), first.confidence(), first.metadata(), first.evidence());
    assertInvalid(withNodes(replaceFirst(valid.nodes(), badKind)));

    FactsArtifact.Node missingParent =
        new FactsArtifact.Node(first.key(), first.kind(), first.name(), first.qualifiedName(), first.language(), first.moduleKey(), "type:java:missing", first.derivation(), first.confidence(), first.metadata(), first.evidence());
    assertInvalid(withNodes(replaceFirst(valid.nodes(), missingParent)));

    FactsArtifact.Node badPath = withEvidence(first, List.of(new FactsArtifact.Evidence("../x.java", 1, 1, 1, 2, "code", null)));
    assertInvalid(withNodes(replaceFirst(valid.nodes(), badPath)));

    FactsArtifact.Node badEvidence =
        withEvidence(first, List.of(new FactsArtifact.Evidence("A.java", 0, 1, 1, 2, "code", null)));
    assertInvalid(withNodes(replaceFirst(valid.nodes(), badEvidence)));

    FactsArtifact.Node badSource =
        withEvidence(first, List.of(new FactsArtifact.Evidence("A.java", 1, 1, 1, 2, "env", null)));
    assertInvalid(withNodes(replaceFirst(valid.nodes(), badSource)));
  }

  @Test
  void rejectsInvalidEdgesAndDiagnostics() {
    FactsArtifact.Edge first = valid.edges().get(0);
    FactsArtifact.Edge dangling =
        new FactsArtifact.Edge(first.key(), first.kind(), first.fromKey(), "type:java:missing", first.discriminator(), first.derivation(), first.confidence(), first.heuristicId(), first.heuristicVersion(), first.attributes(), first.evidence());
    assertInvalid(withEdges(replaceFirstEdge(valid.edges(), dangling)));

    FactsArtifact.Edge badKind =
        new FactsArtifact.Edge(first.key(), "bogus", first.fromKey(), first.toKey(), first.discriminator(), first.derivation(), first.confidence(), first.heuristicId(), first.heuristicVersion(), first.attributes(), first.evidence());
    assertInvalid(withEdges(replaceFirstEdge(valid.edges(), badKind)));

    FactsArtifact.Edge inferredNoHeuristic =
        new FactsArtifact.Edge(first.key(), first.kind(), first.fromKey(), first.toKey(), first.discriminator(), "inferred", null, null, null, first.attributes(), first.evidence());
    assertInvalid(withEdges(replaceFirstEdge(valid.edges(), inferredNoHeuristic)));

    List<FactsArtifact.Edge> duplicated = new ArrayList<>(valid.edges());
    duplicated.add(first);
    assertInvalid(withEdges(duplicated));

    assertInvalid(withDiagnostics(List.of(new FactsArtifact.Diagnostic("bad-code", "warning", "msg", null, null, null, null, null, null))));
    assertInvalid(withDiagnostics(List.of(new FactsArtifact.Diagnostic("GOOD_CODE", "fatal", "msg", null, null, null, null, null, null))));
    assertInvalid(withDiagnostics(List.of(new FactsArtifact.Diagnostic("GOOD_CODE", "warning", " ", "../x", 0, null, null, null, null))));
  }

  private FactsArtifact withNodes(List<FactsArtifact.Node> nodes) {
    return new FactsArtifact(valid.factsVersion(), valid.workerId(), valid.workerVersion(), valid.language(), nodes, valid.edges(), valid.httpCalls(), valid.diagnostics(), valid.coverage());
  }

  private FactsArtifact withEdges(List<FactsArtifact.Edge> edges) {
    return new FactsArtifact(valid.factsVersion(), valid.workerId(), valid.workerVersion(), valid.language(), valid.nodes(), edges, valid.httpCalls(), valid.diagnostics(), valid.coverage());
  }

  private FactsArtifact withDiagnostics(List<FactsArtifact.Diagnostic> diagnostics) {
    return new FactsArtifact(valid.factsVersion(), valid.workerId(), valid.workerVersion(), valid.language(), valid.nodes(), valid.edges(), valid.httpCalls(), diagnostics, valid.coverage());
  }

  private static FactsArtifact withHttpCalls(FactsArtifact facts, List<FactsArtifact.HttpCall> calls) {
    return new FactsArtifact(
        facts.factsVersion(),
        facts.workerId(),
        facts.workerVersion(),
        facts.language(),
        facts.nodes(),
        facts.edges(),
        calls,
        facts.diagnostics(),
        facts.coverage());
  }

  private static FactsArtifact.Node withEvidence(FactsArtifact.Node node, List<FactsArtifact.Evidence> evidence) {
    return new FactsArtifact.Node(node.key(), node.kind(), node.name(), node.qualifiedName(), node.language(), node.moduleKey(), node.parentKey(), node.derivation(), node.confidence(), node.metadata(), evidence);
  }

  private static List<FactsArtifact.Node> replaceFirst(List<FactsArtifact.Node> nodes, FactsArtifact.Node replacement) {
    List<FactsArtifact.Node> copy = new ArrayList<>(nodes);
    copy.set(0, replacement);
    return copy;
  }

  private static List<FactsArtifact.Edge> replaceFirstEdge(List<FactsArtifact.Edge> edges, FactsArtifact.Edge replacement) {
    List<FactsArtifact.Edge> copy = new ArrayList<>(edges);
    copy.set(0, replacement);
    return copy;
  }

  private static void assertInvalid(FactsArtifact facts) {
    assertThatThrownBy(() -> FactsValidator.validate(facts))
        .isInstanceOf(FactsValidationException.class)
        .satisfies(e -> assertThat(((CorrelationException) e).code()).isEqualTo("FACTS_INVALID"));
  }

  private static FactsArtifact load() {
    return load("backend-fixture.json");
  }

  private static FactsArtifact load(String filename) {
    try {
      return MAPPER.readValue(
          Files.readString(Path.of("src/test/resources/fixtures/facts", filename)),
          FactsArtifact.class);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
