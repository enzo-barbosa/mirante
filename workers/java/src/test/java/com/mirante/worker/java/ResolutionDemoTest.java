package com.mirante.worker.java;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.worker.java.facts.DiagnosticFact;
import com.mirante.worker.java.facts.EdgeFact;
import com.mirante.worker.java.facts.Evidence;
import com.mirante.worker.java.facts.FactsArtifact;
import com.mirante.worker.java.facts.KeyFactory;
import com.mirante.worker.java.facts.NodeFact;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ResolutionDemoTest {

  private static final String SERVICE = "com.example.res.service.ResolutionService";
  private static final String SERVICE_KEY = "type:java:" + SERVICE;
  private static final String ACCOUNT_REPO = "com.example.res.repository.AccountRepository";

  private final FactsArtifact artifact = TestFixtures.extract("resolution-demo");
  private final Map<String, NodeFact> nodes = TestFixtures.nodes(artifact);
  private final Map<String, EdgeFact> edgeByKey = TestFixtures.edges(artifact);

  @Test
  void validatesSchemaCoverageAndDeterminism() {
    assertThat(SchemaValidator.facts().validate(TestFixtures.json(artifact))).isEmpty();
    assertThat(FactsJson.toJson(TestFixtures.extract("resolution-demo")))
        .isEqualTo(FactsJson.toJson(artifact));
    Map<String, Integer> metrics = artifact.coverage().metrics();
    assertThat(metrics)
        .containsEntry("java_files", 13)
        .containsEntry("java_parsed", 13)
        .containsEntry("call_sites", 34)
        .containsEntry("calls_resolved", 8)
        .containsEntry("calls_inferred", 13)
        .containsEntry("calls_unresolved", 6)
        .containsEntry("calls_ignored_logging", 2)
        .containsEntry("calls_ambiguous_sites", 1)
        .containsEntry("external_calls", 5)
        .containsEntry("external_urls_unresolved", 3)
        .containsEntry("reads", 3)
        .containsEntry("writes", 3)
        .containsEntry("synthetic_functions", 9)
        .containsEntry("calls_implicit_receiver", 2)
        .containsEntry("calls_project_receiver", 21)
        .containsEntry("calls_project_receiver_resolved", 8)
        .containsEntry("calls_project_receiver_inferred", 13)
        .containsEntry("calls_project_receiver_unresolved", 0)
        .containsEntry("calls_by_heuristic.lombok-accessor", 6)
        .containsEntry("calls_by_heuristic.record-accessor", 1)
        .containsEntry("calls_by_heuristic.project-receiver-fallback", 2)
        .containsEntry("calls_by_heuristic.spring-data-crud", 4)
        .containsEntry("calls_by_heuristic.logging-ignored", 2)
        .containsEntry("calls_by_heuristic.http-client-pattern", 8)
        .containsEntry("calls_unresolved_by_reason.dynamic", 4)
        .containsEntry("calls_unresolved_by_reason.symbol_not_found", 2)
        .containsEntry("calls_unresolved_by_reason.ambiguous", 0)
        .containsEntry("calls_unresolved_by_reason.unsupported", 0);
    assertThat(metrics)
        .containsEntry(
            "calls_resolved",
            metrics.get("calls_resolved"));
    int classified =
        metrics.get("calls_resolved")
            + metrics.get("calls_inferred")
            + metrics.get("calls_unresolved")
            + metrics.get("calls_ignored_logging")
            + metrics.get("external_calls");
    assertThat(classified).isEqualTo(metrics.get("call_sites"));
  }

  @Test
  void extractsLombokAccessorsAndIgnoresLoggingCalls() {
    assertSynthetic(
        "com.example.res.model.Profile", "getDisplayName()", "()", "lombok");
    assertSynthetic("com.example.res.model.Profile", "isActive()", "()", "lombok");
    assertSynthetic(
        "com.example.res.model.Profile", "setDisplayName(String)", "(String)", "lombok");
    assertSynthetic("com.example.res.model.Settings", "getRetries()", "()", "lombok");
    assertThat(nodes)
        .containsKey(functionKey("com.example.res.model.Profile", "getTitle()"));
    NodeFact declaredGetter = nodes.get(functionKey("com.example.res.model.Profile", "getTitle()"));
    assertThat(declaredGetter.derivation()).isEqualTo("direct");
    assertThat(declaredGetter.metadata()).doesNotContainKey("synthetic");
    String lombokAccess =
        functionKey(SERVICE, "lombokAccess(Profile, Settings)");
    EdgeFact getTitle = edge("calls", lombokAccess, functionKey("com.example.res.model.Profile", "getTitle()"));
    assertThat(getTitle.derivation()).isEqualTo("resolved");
    assertThat(getTitle.attributes()).containsEntry("dispatch", "direct").containsEntry("mode", "sync");

    for (String callable :
        List.of(
            "getDisplayName()", "isActive()", "setDisplayName(String)", "getRetries()")) {
      EdgeFact edge =
          edge(
              "calls",
              lombokAccess,
              functionKey(
                  callable.equals("getRetries()")
                      ? "com.example.res.model.Settings"
                      : "com.example.res.model.Profile",
                  callable));
      assertThat(edge.derivation()).isEqualTo("inferred");
      assertThat(edge.heuristicId()).isEqualTo("lombok-accessor");
      assertThat(edge.heuristicVersion()).isEqualTo("1");
      assertThat(edge.confidence()).isEqualTo("high");
      assertThat(edge.attributes()).containsEntry("dispatch", "direct").containsEntry("mode", "sync");
    }
    String localProfile = functionKey(SERVICE, "localProfile()");
    for (String callable : List.of("getDisplayName()", "setDisplayName(String)")) {
      EdgeFact edge =
          edge(
              "calls",
              localProfile,
              functionKey("com.example.res.model.Profile", callable));
      assertThat(edge.heuristicId()).isEqualTo("lombok-accessor");
      assertThat(edge.derivation()).isEqualTo("inferred");
      assertThat(edge.confidence()).isEqualTo("high");
    }

    assertSynthetic(
        "com.example.res.model.AccountSummary", "message()", "()", "record");
    EdgeFact recordAccessor =
        edge(
            "calls",
            functionKey(SERVICE, "repositoryCrud(Account, Orphan)"),
            functionKey("com.example.res.model.AccountSummary", "message()"));
    assertThat(recordAccessor.derivation()).isEqualTo("inferred");
    assertThat(recordAccessor.heuristicId()).isEqualTo("record-accessor");
    assertThat(recordAccessor.heuristicVersion()).isEqualTo("1");
    assertThat(recordAccessor.confidence()).isEqualTo("high");
    assertThat(recordAccessor.attributes()).containsEntry("dispatch", "direct").containsEntry("mode", "sync");

    assertThat(artifact.nodes())
        .noneMatch(n -> n.kind().equals("unresolved") && List.of("info", "debug").contains(n.name()));
    assertThat(artifact.edges())
        .noneMatch(
            e ->
                e.kind().equals("calls")
                    && (e.toKey().contains("#info") || e.toKey().contains("#debug")));
    assertThat(artifact.coverage().metrics())
        .containsEntry("calls_ignored_logging", 2)
        .containsEntry("calls_by_heuristic.logging-ignored", 2);
  }

  @Test
  void extractsSpringDataCrudQueriesAndDataAccess() {
    assertSynthetic(ACCOUNT_REPO, "save(Account)", "(Account)", "spring-data");
    assertSynthetic(ACCOUNT_REPO, "findById(Long)", "(Long)", "spring-data");
    assertSynthetic(ACCOUNT_REPO, "deleteById(Long)", "(Long)", "spring-data");
    assertSynthetic(
        "com.example.res.repository.OrphanRepository", "save(Orphan)", "(Orphan)", "spring-data");

    String repositoryCrud = functionKey(SERVICE, "repositoryCrud(Account, Orphan)");
    for (String callable : List.of("save(Account)", "findById(Long)", "deleteById(Long)")) {
      EdgeFact call =
          edge("calls", repositoryCrud, functionKey(ACCOUNT_REPO, callable));
      assertThat(call.derivation()).isEqualTo("inferred");
      assertThat(call.heuristicId()).isEqualTo("spring-data-crud");
      assertThat(call.heuristicVersion()).isEqualTo("1");
      assertThat(call.confidence()).isEqualTo("high");
      assertThat(call.attributes()).containsEntry("dispatch", "proxy").containsEntry("mode", "sync");
    }
    for (String declared :
        List.of("findByName(String)", "findActive()", "purgeNative(Long)")) {
      EdgeFact call = edge("calls", repositoryCrud, functionKey(ACCOUNT_REPO, declared));
      assertThat(call.derivation()).isEqualTo("resolved");
      assertThat(call.attributes()).containsEntry("dispatch", "interface");
    }
    EdgeFact orphanSave =
        edge(
            "calls",
            repositoryCrud,
            functionKey("com.example.res.repository.OrphanRepository", "save(Orphan)"));
    assertThat(orphanSave.heuristicId()).isEqualTo("spring-data-crud");

    String accountTable = "table:postgres:public.account";
    EdgeFact findByName =
        relation("reads", functionKey(ACCOUNT_REPO, "findByName(String)"), accountTable);
    assertThat(findByName.attributes())
        .containsEntry("operation", "select")
        .containsEntry("via", "derived_query");
    assertThat(findByName.heuristicId()).isEqualTo("spring-data-query-method");
    assertThat(findByName.derivation()).isEqualTo("inferred");
    assertThat(findByName.confidence()).isEqualTo("medium");

    EdgeFact findActive = relation("reads", functionKey(ACCOUNT_REPO, "findActive()"), accountTable);
    assertThat(findActive.attributes())
        .containsEntry("operation", "select")
        .containsEntry("via", "query");

    EdgeFact purge = relation("writes", functionKey(ACCOUNT_REPO, "purgeNative(Long)"), accountTable);
    assertThat(purge.attributes())
        .containsEntry("operation", "delete")
        .containsEntry("via", "native");

    EdgeFact findById =
        relation("reads", functionKey(ACCOUNT_REPO, "findById(Long)"), accountTable);
    assertThat(findById.heuristicId()).isEqualTo("spring-data-crud");
    assertThat(findById.attributes())
        .containsEntry("operation", "select")
        .containsEntry("via", "jpa_method");
    EdgeFact save = relation("writes", functionKey(ACCOUNT_REPO, "save(Account)"), accountTable);
    assertThat(save.attributes()).containsEntry("operation", "any").containsEntry("via", "jpa_method");
    EdgeFact delete =
        relation("writes", functionKey(ACCOUNT_REPO, "deleteById(Long)"), accountTable);
    assertThat(delete.attributes())
        .containsEntry("operation", "delete")
        .containsEntry("via", "jpa_method");

    assertThat(artifact.edges().stream().filter(e -> e.kind().equals("reads")).count()).isEqualTo(3);
    assertThat(artifact.edges().stream().filter(e -> e.kind().equals("writes")).count()).isEqualTo(3);
    assertThat(nodes.keySet()).noneMatch(k -> k.contains("orphan"));
    assertThat(diagnostics("REPOSITORY_TABLE_UNRESOLVED")).hasSize(1);
    DiagnosticFact missingTable = diagnostics("REPOSITORY_TABLE_UNRESOLVED").get(0);
    assertThat(missingTable.details())
        .containsEntry("repo", "com.example.res.repository.OrphanRepository")
        .containsEntry("entity", "com.example.res.domain.Orphan");

    DiagnosticFact generic = diagnostics("REPOSITORY_ENTITY_UNRESOLVED").get(0);
    assertThat(generic.details())
        .containsEntry("repo", "com.example.res.repository.GenericRepository")
        .containsEntry("supertype", "JpaRepository")
        .containsEntry("entityType", "T");
    assertThat(nodes.keySet())
        .noneMatch(k -> k.startsWith("function:java:com.example.res.repository.GenericRepository#"));
  }

  @Test
  void appliesProjectReceiverFallbackAndMarksAmbiguityWithDiagnostic() {
    String fallback = functionKey(SERVICE, "fallback(ExternalPayload)");
    EdgeFact single =
        edge("calls", fallback, functionKey(SERVICE, "single(ExternalPayload)"));
    assertThat(single.derivation()).isEqualTo("inferred");
    assertThat(single.heuristicId()).isEqualTo("project-receiver-fallback");
    assertThat(single.confidence()).isEqualTo("medium");
    assertThat(single.attributes()).containsEntry("dispatch", "direct").containsEntry("mode", "sync");

    EdgeFact helperA =
        edge("calls", fallback, functionKey(SERVICE, "helper(ExternalPayload)"));
    EdgeFact helperB =
        edge("calls", fallback, functionKey(SERVICE, "helper(OtherExternal)"));
    for (EdgeFact ambiguous : List.of(helperA, helperB)) {
      assertThat(ambiguous.derivation()).isEqualTo("inferred");
      assertThat(ambiguous.heuristicId()).isEqualTo("project-receiver-fallback");
      assertThat(ambiguous.confidence()).isEqualTo("low");
      assertThat(ambiguous.evidence()).hasSize(1);
    }
    assertThat(helperA.evidence()).isEqualTo(helperB.evidence());
    DiagnosticFact diagnostic = diagnostics("CALL_AMBIGUOUS").get(0);
    assertThat(diagnostic.details())
        .containsEntry("caller", fallback)
        .containsEntry("method", "helper")
        .containsEntry("arity", 1)
        .containsEntry("kind", "call");
    assertThat(diagnostic.details().get("candidates"))
        .isEqualTo(
            List.of(
                functionKey(SERVICE, "helper(ExternalPayload)"),
                functionKey(SERVICE, "helper(OtherExternal)")));
  }

  @Test
  void keepsUnresolvedCallsVisibleWithReasonAndCoverage() {
    List<NodeFact> unresolved = unresolvedNodes();
    assertThat(unresolved).hasSize(7);
    assertThat(unresolved.stream().filter(n -> n.metadata().get("expectedKind").equals("function")).toList())
        .hasSize(3);
    assertThat(unresolved.stream().filter(n -> n.metadata().get("expectedKind").equals("external_service")).toList())
        .hasSize(3);
    assertThat(unresolved.stream().filter(n -> n.metadata().get("expectedKind").equals("type")).toList())
        .hasSize(1);

    NodeFact externalCallUnresolved =
        unresolved.stream().filter(n -> n.name().equals("call")).findFirst().orElseThrow();
    assertThat(externalCallUnresolved.metadata())
        .containsEntry("reason", "symbol_not_found")
        .containsEntry("expectedKind", "function")
        .containsEntry("hint", "com.external.ExternalClient.call/0");
    NodeFact dynamicTrim =
        unresolved.stream()
            .filter(n -> n.name().equals("trim") && n.metadata().get("reason").equals("dynamic"))
            .findFirst()
            .orElseThrow();
    assertThat(dynamicTrim.metadata()).containsEntry("expectedKind", "function");
    NodeFact stringTrim =
        unresolved.stream()
            .filter(n -> n.name().equals("trim") && n.metadata().get("reason").equals("symbol_not_found"))
            .findFirst()
            .orElseThrow();
    assertThat(stringTrim.metadata()).containsEntry("hint", "String.trim/0");
    assertThat(unresolved)
        .anySatisfy(
            n -> {
              assertThat(n.name()).isEqualTo("JpaRepository");
              assertThat(n.metadata()).containsEntry("expectedKind", "type");
            });
    assertThat(artifact.coverage().metrics())
        .containsEntry("calls_unresolved", 6)
        .containsEntry("calls_unresolved_by_reason.dynamic", 4)
        .containsEntry("calls_unresolved_by_reason.symbol_not_found", 2);
  }

  @Test
  void extractsExternalCallsConfigAllowlistAndSanitizesUrls() {
    String caller = functionKey(SERVICE, "externalCalls(String)");
    List<EdgeFact> externalEdges =
        artifact.edges().stream()
            .filter(e -> e.kind().equals("calls_external") && e.fromKey().equals(caller))
            .toList();
    assertThat(externalEdges).hasSize(8);
    long resolved = externalEdges.stream().filter(e -> e.derivation().equals("inferred")).count();
    long unresolved = externalEdges.stream().filter(e -> e.derivation().equals("direct")).count();
    assertThat(resolved).isEqualTo(5);
    assertThat(unresolved).isEqualTo(3);

    assertExternal(
        externalEdges, "resttemplate", "GET", "https://api.partner.example/v1/items", false);
    assertExternal(
        externalEdges, "resttemplate", "POST", "https://api.partner.example/v1/orders", false);
    EdgeFact restClient =
        assertExternal(
            externalEdges,
            "restclient",
            "GET",
            "https://payments.example.com/api/v1/charges/1",
            true);
    assertThat(restClient.evidence())
        .anySatisfy(
            ev -> {
              assertThat(ev.sourceType()).isEqualTo("config");
              assertThat(ev.path()).isEqualTo("src/main/resources/application.yml");
              assertThat(ev.startLine()).isEqualTo(2);
            });
    assertExternal(
        externalEdges,
        "webclient",
        "POST",
        "https://reports.example.com/api/v2/jobs",
        false);
    EdgeFact feign =
        assertExternal(
            externalEdges,
            "feign",
            "GET",
            "https://accounts.example.com/v1/accounts/{id}",
            true);
    assertThat(feign.evidence()).anyMatch(ev -> ev.sourceType().equals("config") && ev.startLine() == 5);

    assertThat(nodes.keySet())
        .contains(
            "external_service:http:https://api.partner.example",
            "external_service:http:https://payments.example.com",
            "external_service:http:https://reports.example.com",
            "external_service:http:https://accounts.example.com")
        .noneMatch(k -> k.contains("unknown"));

    List<DiagnosticFact> unresolvedUrl = diagnostics("EXTERNAL_URL_UNRESOLVED");
    assertThat(unresolvedUrl).hasSize(3);
    assertThat(unresolvedUrl)
        .extracting(d -> d.details().get("client"))
        .containsExactlyInAnyOrder("resttemplate", "restclient", "feign");
    assertThat(unresolvedUrl)
        .allSatisfy(
            d -> {
              assertThat(d.details()).containsEntry("reason", "dynamic");
              assertThat(d.details().get("hint")).isNotNull();
            });
    List<NodeFact> unresolvedExternal =
        unresolvedNodes().stream()
            .filter(n -> n.metadata().get("expectedKind").equals("external_service"))
            .toList();
    assertThat(unresolvedExternal)
        .extracting(NodeFact::name)
        .containsExactlyInAnyOrder("resttemplate", "restclient", "feign");
    assertThat(artifact.coverage().metrics())
        .containsEntry("external_calls", 5)
        .containsEntry("external_urls_unresolved", 3);

    String json = FactsJson.toJson(artifact);
    for (String secret :
        List.of(
            "super-secret-token",
            "db-secret-password",
            "secret-db",
            "super-secret-query",
            "payments.api-key",
            "spring.datasource",
            "token=",
            "unknown.base-url")) {
      assertThat(json).as("segredo/chave não allowlistada não pode vazar: %s", secret).doesNotContain(secret);
    }
    assertThat(externalEdges).filteredOn(e -> e.derivation().equals("inferred"))
        .allSatisfy(
            e -> {
              assertThat(e.attributes().get("target").toString()).doesNotContain("?").doesNotContain("#");
              assertThat(e.attributes().get("target").toString()).startsWith("https://");
              assertThat(e.evidence()).isNotEmpty();
            });
  }

  @Test
  void marksAsyncCallsAndResolvesProjectConstructors() {
    String asyncCalls = functionKey(SERVICE, "asyncCalls()");
    EdgeFact notify =
        edge(
            "calls",
            asyncCalls,
            functionKey("com.example.res.service.AsyncNotifier", "notifyUser(String)"));
    assertThat(notify.attributes()).containsEntry("mode", "async").containsEntry("dispatch", "direct");
    assertThat(notify.derivation()).isEqualTo("resolved");
    EdgeFact sync =
        edge("calls", asyncCalls, functionKey("com.example.res.service.AsyncNotifier", "syncWork()"));
    assertThat(sync.attributes()).containsEntry("mode", "sync");
    EdgeFact future =
        edge(
            "calls",
            asyncCalls,
            functionKey("com.example.res.service.AsyncNotifier", "futureResult()"));
    assertThat(future.attributes()).containsEntry("mode", "async");
    assertThat(nodes.get(functionKey("com.example.res.service.AsyncNotifier", "notifyUser(String)"))
            .metadata()
            .get("annotations"))
        .isEqualTo(List.of("Async"));

    EdgeFact constructor =
        edge(
            "calls",
            functionKey(SERVICE, "repositoryCrud(Account, Orphan)"),
            functionKey("com.example.res.model.AccountSummary", "AccountSummary(String)"));
    assertThat(constructor.derivation()).isEqualTo("resolved");
    assertThat(constructor.attributes()).containsEntry("dispatch", "direct").containsEntry("mode", "sync");
  }

  @Test
  void everyEvidenceAndDiagnosticSpanIsValid() {
    Map<String, List<String>> linesCache = new TreeMap<>();
    for (NodeFact node : artifact.nodes()) {
      for (Evidence evidence : node.evidence()) assertEvidence(node.key(), evidence);
    }
    for (EdgeFact edge : artifact.edges()) {
      for (Evidence evidence : edge.evidence()) assertEvidence(edge.key(), evidence);
    }
    assertThat(artifact.diagnostics())
        .extracting(DiagnosticFact::code)
        .containsExactlyInAnyOrder(
            "CALL_AMBIGUOUS",
            "EXTERNAL_URL_UNRESOLVED",
            "EXTERNAL_URL_UNRESOLVED",
            "EXTERNAL_URL_UNRESOLVED",
            "REPOSITORY_ENTITY_UNRESOLVED",
            "REPOSITORY_TABLE_UNRESOLVED");
    assertThat(artifact.diagnostics()).allSatisfy(d -> assertThat(d.path()).isNotNull());
  }

  private void assertEvidence(String owner, Evidence evidence) {
    assertThat(evidence.path()).doesNotStartWith("/").doesNotContain("..").doesNotContain("\\");
    assertThat(evidence.sourceType()).isIn("code", "config", "migration", "manifest");
    List<String> lines;
    try {
      lines = Files.readAllLines(TestFixtures.path("resolution-demo").resolve(evidence.path()));
    } catch (IOException e) {
      throw new AssertionError("Evidência " + owner + " aponta arquivo inexistente: " + evidence.path(), e);
    }
    assertThat(evidence.startLine()).isBetween(1, lines.size());
    assertThat(evidence.endLine()).isBetween(evidence.startLine(), lines.size());
    assertThat(evidence.startCol()).isGreaterThanOrEqualTo(1);
    assertThat(evidence.endCol()).isGreaterThanOrEqualTo(1);
  }

  private void assertSynthetic(
      String ownerFqn, String nameAndParams, String paramSuffix, String generatedBy) {
    String key = functionKey(ownerFqn, nameAndParams);
    NodeFact node = nodes.get(key);
    assertThat(node).as("função sintética %s", key).isNotNull();
    assertThat(node.kind()).isEqualTo("function");
    assertThat(node.parentKey()).isEqualTo("type:java:" + ownerFqn);
    assertThat(node.derivation()).isEqualTo("inferred");
    assertThat(node.confidence()).isEqualTo("high");
    assertThat(node.metadata())
        .containsEntry("synthetic", true)
        .containsEntry("generatedBy", generatedBy)
        .containsEntry("signature", nameAndParams)
        .containsEntry("visibility", "public");
    assertThat(node.evidence()).isNotEmpty();
    assertThat(node.metadata().get("signature").toString()).endsWith(paramSuffix);
  }

  private EdgeFact assertExternal(
      List<EdgeFact> edges, String client, String method, String target, boolean expectConfig) {
    EdgeFact match =
        edges.stream()
            .filter(
                e ->
                    client.equals(e.attributes().get("client"))
                        && method.equals(e.attributes().get("httpMethod"))
                        && target.equals(e.attributes().get("target")))
            .findFirst()
            .orElseThrow(() -> new AssertionError("chamada externa ausente: " + client + " " + method + " " + target));
    assertThat(match.derivation()).isEqualTo("inferred");
    assertThat(match.heuristicId()).isEqualTo("http-client-pattern");
    assertThat(match.heuristicVersion()).isEqualTo("1");
    assertThat(match.confidence()).isEqualTo("medium");
    assertThat(match.attributes()).containsEntry("protocol", "https").containsEntry("client", client);
    assertThat(match.toKey()).startsWith("external_service:http:https://");
    NodeFact service = nodes.get(match.toKey());
    assertThat(service).isNotNull();
    assertThat(service.kind()).isEqualTo("external_service");
    assertThat(service.metadata())
        .containsEntry("category", "http_api")
        .containsEntry("protocol", "https");
    if (expectConfig) {
      assertThat(match.evidence()).anyMatch(ev -> ev.sourceType().equals("config"));
    }
    return match;
  }

  private List<NodeFact> unresolvedNodes() {
    return artifact.nodes().stream().filter(n -> n.kind().equals("unresolved")).toList();
  }

  private List<DiagnosticFact> diagnostics(String code) {
    return artifact.diagnostics().stream().filter(d -> d.code().equals(code)).toList();
  }

  private EdgeFact edge(String kind, String fromKey, String toKey) {
    List<EdgeFact> matches =
        artifact.edges().stream()
            .filter(
                e ->
                    e.kind().equals(kind)
                        && e.fromKey().equals(fromKey)
                        && e.toKey().equals(toKey))
            .toList();
    assertThat(matches).as("relação %s %s -> %s", kind, fromKey, toKey).hasSize(1);
    return matches.get(0);
  }

  private EdgeFact relation(String kind, String fromKey, String toKey) {
    return edge(kind, fromKey, toKey);
  }

  private static String functionKey(String ownerFqn, String signature) {
    int open = signature.indexOf('(');
    String name = signature.substring(0, open);
    String params = signature.substring(open + 1, signature.length() - 1);
    return KeyFactory.functionKey(ownerFqn, name, params);
  }
}
