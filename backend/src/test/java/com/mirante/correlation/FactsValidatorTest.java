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


  @Test
  void acceptsRuleFactsAndRejectsInvalidRuleFactsAndReferences() {
    FactsArtifact withRules = withRuleFacts(valid, validRuleFacts());
    FactsValidator.validate(withRules);

    FactsArtifact.RuleFacts good = validRuleFacts();
    assertInvalid(
        withRuleFacts(
            valid,
            new FactsArtifact.RuleFacts(
                List.of(new FactsArtifact.FunctionRule("function:java:missing#x()", "void", false, false, false, false)),
                good.loops(),
                good.callSites(),
                good.associations(),
                good.associationAccesses(),
                good.repositoryQueries(),
                good.config())));
    assertInvalid(
        withRuleFacts(
            valid,
            new FactsArtifact.RuleFacts(
                List.of(new FactsArtifact.FunctionRule(good.functions().get(0).functionKey(), "void", false, false, false, false)),
                List.of(good.loops().get(0), good.loops().get(0)),
                good.callSites(),
                good.associations(),
                good.associationAccesses(),
                good.repositoryQueries(),
                good.config())));
    assertInvalid(
        withRuleFacts(
            valid,
            new FactsArtifact.RuleFacts(
                good.functions(),
                List.of(new FactsArtifact.LoopRule("loop:x", good.loops().get(0).functionKey(), "bogus", true, codeEvidence())),
                good.callSites(),
                good.associations(),
                good.associationAccesses(),
                good.repositoryQueries(),
                good.config())));
    FactsArtifact.CallSiteRule goodSite = good.callSites().get(0);
    assertInvalid(
        withRuleFacts(
            valid,
            new FactsArtifact.RuleFacts(
                good.functions(),
                good.loops(),
                List.of(new FactsArtifact.CallSiteRule(goodSite.callerKey(), "function:java:missing#x()", goodSite.edgeKind(), "resolved", null, null, null, 0, true, goodSite.blockId(), 0, List.of(), List.of(), List.of(), codeEvidence())),
                good.associations(),
                good.associationAccesses(),
                good.repositoryQueries(),
                good.config())));
    assertInvalid(
        withRuleFacts(
            valid,
            new FactsArtifact.RuleFacts(
                good.functions(),
                good.loops(),
                List.of(new FactsArtifact.CallSiteRule(goodSite.callerKey(), goodSite.targetKey(), "calls", "inferred", null, null, null, 0, true, goodSite.blockId(), 0, List.of(), List.of(), List.of(), codeEvidence())),
                good.associations(),
                good.associationAccesses(),
                good.repositoryQueries(),
                good.config())));
    assertInvalid(
        withRuleFacts(
            valid,
            new FactsArtifact.RuleFacts(
                good.functions(),
                good.loops(),
                List.of(new FactsArtifact.CallSiteRule(goodSite.callerKey(), goodSite.targetKey(), "calls", "resolved", null, null, null, 0, true, goodSite.blockId(), 0, List.of("a"), List.of("a"), List.of("loop:missing"), codeEvidence())),
                good.associations(),
                good.associationAccesses(),
                good.repositoryQueries(),
                good.config())));
    assertInvalid(
        withRuleFacts(
            valid,
            new FactsArtifact.RuleFacts(
                good.functions(),
                good.loops(),
                good.callSites(),
                List.of(new FactsArtifact.AssociationRule(good.associations().get(0).ownerTypeKey(), good.associations().get(0).ownerType(), "items", "OrderItem", "OneToMany", "BATCH", true, codeEvidence())),
                good.associationAccesses(),
                good.repositoryQueries(),
                good.config())));
    assertInvalid(
        withRuleFacts(
            valid,
            new FactsArtifact.RuleFacts(
                good.functions(),
                good.loops(),
                good.callSites(),
                good.associations(),
                List.of(new FactsArtifact.AssociationAccessRule(goodSite.callerKey(), good.associations().get(0).ownerTypeKey(), "items", "MAYBE", List.of(good.loops().get(0).id()), codeEvidence())),
                good.repositoryQueries(),
                good.config())));
    assertInvalid(
        withRuleFacts(
            valid,
            new FactsArtifact.RuleFacts(
                good.functions(),
                good.loops(),
                good.callSites(),
                good.associations(),
                good.associationAccesses(),
                List.of(new FactsArtifact.RepositoryQueryRule(goodSite.callerKey(), List.of("offset"), false, false, codeEvidence())),
                good.config())));
    assertInvalid(
        withRuleFacts(
            valid,
            new FactsArtifact.RuleFacts(
                good.functions(),
                good.loops(),
                good.callSites(),
                good.associations(),
                good.associationAccesses(),
                good.repositoryQueries(),
                List.of(new FactsArtifact.ConfigRule("spring.datasource.password", "true", configEvidence())))));
    assertInvalid(
        withRuleFacts(
            valid,
            new FactsArtifact.RuleFacts(
                good.functions(),
                good.loops(),
                good.callSites(),
                good.associations(),
                good.associationAccesses(),
                good.repositoryQueries(),
                List.of(new FactsArtifact.ConfigRule("spring.jpa.open-in-view", "true", codeEvidence())))));
    assertInvalid(
        withRuleFacts(
            valid,
            new FactsArtifact.RuleFacts(null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of())));
  }

  private FactsArtifact.RuleFacts validRuleFacts() {
    String functionKey = "function:java:com.example.shop.service.OrderServiceImpl#place(Order)";
    String typeKey = "type:java:com.example.shop.domain.Order";
    String loopId = "loop:0123456789abcdef";
    FactsArtifact.Evidence code = codeEvidence();
    FactsArtifact.Evidence config = configEvidence();
    return new FactsArtifact.RuleFacts(
        List.of(new FactsArtifact.FunctionRule(functionKey, "Order", false, true, false, false)),
        List.of(new FactsArtifact.LoopRule(loopId, functionKey, "foreach", true, code)),
        List.of(
            new FactsArtifact.CallSiteRule(
                functionKey,
                functionKey,
                "calls",
                "resolved",
                null,
                null,
                null,
                0,
                true,
                "block:0123456789abcdef",
                0,
                List.of("order"),
                List.of("id"),
                List.of(loopId),
                code)),
        List.of(
            new FactsArtifact.AssociationRule(
                typeKey,
                "com.example.shop.domain.Order",
                "items",
                "OrderItem",
                "OneToMany",
                "LAZY",
                false,
                code)),
        List.of(
            new FactsArtifact.AssociationAccessRule(
                functionKey, typeKey, "items", "LAZY", List.of(loopId), code)),
        List.of(
            new FactsArtifact.RepositoryQueryRule(
                functionKey, List.of("pageable", "page"), false, true, code)),
        List.of(new FactsArtifact.ConfigRule("spring.jpa.open-in-view", "true", config)));
  }

  private static FactsArtifact.Evidence codeEvidence() {
    return new FactsArtifact.Evidence(
        "src/main/java/com/example/shop/service/OrderServiceImpl.java",
        10,
        5,
        10,
        30,
        "code",
        null);
  }

  private static FactsArtifact.Evidence configEvidence() {
    return new FactsArtifact.Evidence(
        "src/main/resources/application.yml", 3, 1, 3, 22, "config", null);
  }

  private static FactsArtifact withRuleFacts(FactsArtifact facts, FactsArtifact.RuleFacts ruleFacts) {
    return new FactsArtifact(
        facts.factsVersion(),
        facts.workerId(),
        facts.workerVersion(),
        facts.language(),
        facts.nodes(),
        facts.edges(),
        facts.httpCalls(),
        facts.diagnostics(),
        facts.coverage(),
        ruleFacts);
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
