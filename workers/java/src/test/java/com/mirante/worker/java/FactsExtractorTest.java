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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class FactsExtractorTest {

  private static final String MODULE_KEY = "module:maven:com.example:spring-demo";
  private static final String CONTROLLER = "com.example.demo.web.ChatController";
  private static final String CONTROLLER_KEY = "type:java:" + CONTROLLER;

  private final FactsArtifact artifact = TestFixtures.extract("spring-demo");
  private final Map<String, NodeFact> nodes = TestFixtures.nodes(artifact);
  private final Map<String, EdgeFact> edges = TestFixtures.edges(artifact);

  @Test
  void emitsDeterministicFactsV0ThatValidateAgainstSchema() {
    String first = FactsJson.toJson(artifact);
    String second = FactsJson.toJson(TestFixtures.extract("spring-demo"));
    assertThat(second).isEqualTo(first);

    assertThat(SchemaValidator.facts().validate(TestFixtures.json(artifact))).isEmpty();
    assertThat(artifact.factsVersion()).isEqualTo("v0");
    assertThat(artifact.workerId()).isEqualTo("java-analyzer");
    assertThat(artifact.workerVersion()).isEqualTo("0.1.0");
    assertThat(artifact.language()).isEqualTo("java");
    assertThat(artifact.httpCalls()).isEmpty();
    assertThat(artifact.diagnostics()).isEmpty();
  }

  @Test
  void outputsNodesEdgesAndEvidenceInCanonicalOrder() {
    List<String> nodeKeys = artifact.nodes().stream().map(NodeFact::key).toList();
    assertThat(nodeKeys).isSorted();
    List<String> edgeKeys = artifact.edges().stream().map(EdgeFact::key).toList();
    assertThat(edgeKeys).isSorted();
    for (NodeFact node : artifact.nodes()) assertEvidenceSorted(node.evidence());
    for (EdgeFact edge : artifact.edges()) assertEvidenceSorted(edge.evidence());
  }

  @Test
  void extractsModuleFromMavenPom() {
    NodeFact module = nodes.get(MODULE_KEY);
    assertThat(module).isNotNull();
    assertThat(module.kind()).isEqualTo("module");
    assertThat(module.name()).isEqualTo("spring-demo");
    assertThat(module.qualifiedName()).isEqualTo("com.example:spring-demo");
    assertThat(module.moduleKey()).isNull();
    assertThat(module.derivation()).isEqualTo("direct");
    assertThat(module.metadata())
        .containsEntry("artifactId", "spring-demo")
        .containsEntry("groupId", "com.example")
        .containsEntry("buildTool", "maven")
        .containsEntry("derivationSource", "maven");
    Evidence evidence = module.evidence().get(0);
    assertThat(evidence.path()).isEqualTo("pom.xml");
    assertThat(evidence.sourceType()).isEqualTo("manifest");
    assertValidSpan("spring-demo", evidence);
  }

  @Test
  void extractsTypesStereotypesAnnotationsAndNestedTypes() {
    assertThat(typeNode("com.example.demo.DemoApplication"))
        .satisfies(
            type -> {
              assertThat(type.kind()).isEqualTo("type");
              assertThat(type.metadata())
                  .containsEntry("symbolKind", "class")
                  .containsEntry("stereotype", "configuration")
                  .containsEntry("annotations", List.of("SpringBootApplication"));
            });
    assertThat(typeNode("com.example.demo.web.ChatController"))
        .satisfies(
            type ->
                assertThat(type.metadata())
                    .containsEntry("symbolKind", "class")
                    .containsEntry("stereotype", "controller")
                    .containsEntry("annotations", List.of("RequestMapping", "RestController")));
    assertThat(typeNode("com.example.demo.service.ChatService"))
        .satisfies(
            type ->
                assertThat(type.metadata())
                    .containsEntry("stereotype", "service")
                    .containsEntry("annotations", List.of("Service")));
    assertThat(typeNode("com.example.demo.repository.ChatRepository"))
        .satisfies(
            type ->
                assertThat(type.metadata())
                    .containsEntry("symbolKind", "interface")
                    .containsEntry("stereotype", "repository"));
    assertThat(typeNode("com.example.demo.domain.ChatMessage"))
        .satisfies(
            type ->
                assertThat(type.metadata())
                    .containsEntry("stereotype", "entity")
                    .containsEntry("annotations", List.of("Entity", "Table")));
    assertThat(typeNode("com.example.demo.model.Status"))
        .satisfies(type -> assertThat(type.metadata()).containsEntry("symbolKind", "enum"));
    assertThat(typeNode("com.example.demo.model.ChatSummary"))
        .satisfies(type -> assertThat(type.metadata()).containsEntry("symbolKind", "record"));
    assertThat(typeNode("com.example.demo.model.Marker"))
        .satisfies(type -> assertThat(type.metadata()).containsEntry("symbolKind", "annotation"));
    assertThat(typeNode("com.example.demo.jobs.RetentionJob"))
        .satisfies(type -> assertThat(type.metadata()).containsEntry("stereotype", "job"));
    assertThat(typeNode("com.example.demo.events.ChatListener"))
        .satisfies(type -> assertThat(type.metadata()).containsEntry("stereotype", "listener"));
    assertThat(typeNode("com.example.demo.nested.Outer.Inner"))
        .satisfies(
            type -> {
              assertThat(type.name()).isEqualTo("Inner");
              assertThat(type.qualifiedName()).isEqualTo("com.example.demo.nested.Outer.Inner");
            });
    assertThat(typeNode("com.example.demo.model.BaseEntity").metadata())
        .containsEntry("stereotype", "unknown");
  }

  @Test
  void extractsFunctionsConstructorsAnnotationMembersAndVisibility() {
    NodeFact send =
        node("function:java:com.example.demo.service.ChatService#send(Long, String)");
    assertThat(send.kind()).isEqualTo("function");
    assertThat(send.parentKey())
        .isEqualTo("type:java:com.example.demo.service.ChatService");
    assertThat(send.metadata())
        .containsEntry("ownerKey", "type:java:com.example.demo.service.ChatService")
        .containsEntry("signature", "send(Long, String)")
        .containsEntry("visibility", "public")
        .containsEntry("isStatic", false)
        .containsEntry("isConstructor", false)
        .containsEntry("annotations", List.of("Transactional"));

    assertThat(function(CONTROLLER, "helper", "").metadata())
        .containsEntry("visibility", "private");
    assertThat(function(CONTROLLER, "get", "Long").metadata())
        .containsEntry("visibility", "public");
    assertThat(function(CONTROLLER, "get", "String").metadata())
        .containsEntry("visibility", "public");
    assertThat(function("com.example.demo.web.BaseController", "normalize", "String").metadata())
        .containsEntry("visibility", "protected");
    assertThat(function("com.example.demo.jobs.RetentionJob", "purge", "").metadata())
        .containsEntry("visibility", "package-private")
        .containsEntry("annotations", List.of("Scheduled"));
    assertThat(function("com.example.demo.model.Printable", "label", "").metadata())
        .containsEntry("visibility", "public");
    assertThat(function("com.example.demo.model.Printable", "helper", "").metadata())
        .containsEntry("visibility", "private");

    NodeFact compact =
        node("function:java:com.example.demo.model.ChatSummary#ChatSummary(String, int)");
    assertThat(compact.metadata())
        .containsEntry("isConstructor", true)
        .containsEntry("visibility", "public")
        .containsEntry("signature", "ChatSummary(String, int)");

    NodeFact annotationMember =
        node("function:java:com.example.demo.model.Marker#value()");
    assertThat(annotationMember.metadata())
        .containsEntry("visibility", "public")
        .containsEntry("isConstructor", false);

    NodeFact auditConstructor =
        node("function:java:com.example.demo.service.AuditService#AuditService(Clock)");
    assertThat(auditConstructor.metadata())
        .containsEntry("isConstructor", true)
        .containsEntry("annotations", List.of("Autowired"));
    assertThat(nodes).containsKey("function:java:com.example.demo.service.AuditService#AuditService(String)");
    assertThat(nodes).containsKey("function:java:com.example.demo.nested.Outer.Inner#ping()");
  }

  @Test
  void extractsEndpointsAndHandledByEdges() {
    assertEndpoint("GET", "/api/chats/{id}", CONTROLLER, "get", "Long");
    assertEndpoint("POST", "/api/chats/messages", CONTROLLER, "post", "String");
    assertEndpoint("POST", "/api/chats/messages/batch", CONTROLLER, "post", "String");
    assertEndpoint("GET", "/api/chats/status", CONTROLLER, "status", "");
    assertEndpoint("POST", "/api/chats/status", CONTROLLER, "status", "");
    assertEndpoint("ANY", "/api/chats/any", CONTROLLER, "anyMethod", "");

    List<NodeFact> endpoints =
        artifact.nodes().stream().filter(n -> "endpoint".equals(n.kind())).toList();
    assertThat(endpoints).hasSize(6);
    for (NodeFact endpoint : endpoints) {
      assertThat(endpoint.metadata())
          .containsEntry("framework", "spring_mvc")
          .containsKey("httpMethod")
          .containsKey("path");
      assertThat(endpoint.moduleKey()).isEqualTo(MODULE_KEY);
    }
    for (EdgeFact edge : artifact.edges()) {
      if ("handled_by".equals(edge.kind())) {
        assertThat(edge.fromKey()).startsWith("endpoint:http:");
        assertThat(edge.toKey()).startsWith("function:java:");
        assertThat(edge.derivation()).isEqualTo("direct");
        assertThat(edge.evidence())
            .anyMatch(e -> e.path().endsWith("ChatController.java") && e.sourceType().equals("code"));
      }
    }
  }

  @Test
  void extractsTablesFromMigrationsIgnoringCommentsAndStrings() {
    assertThat(nodes).containsKeys(
        "table:postgres:public.chat_message",
        "table:postgres:public.radar_config",
        "table:postgres:app.audit_log");
    for (String key : List.of(
        "table:postgres:public.chat_message",
        "table:postgres:public.radar_config",
        "table:postgres:app.audit_log")) {
      NodeFact table = nodes.get(key);
      assertThat(table.kind()).isEqualTo("table");
      assertThat(table.language()).isEqualTo("sql");
      assertThat(table.moduleKey()).isEqualTo(MODULE_KEY);
      assertThat(table.metadata()).containsEntry("origin", "migration");
      assertThat(table.evidence().get(0).sourceType()).isEqualTo("migration");
      assertThat(table.evidence().get(0).path())
          .isEqualTo("src/main/resources/db/migration/V1__init.sql");
      assertValidSpan("spring-demo", table.evidence().get(0));
    }
    assertThat(nodes.keySet()).noneMatch(k -> k.contains("commented_fake"));
    assertThat(nodes.keySet()).noneMatch(k -> k.contains("string_fake"));
  }

  @Test
  void mapsEntitiesToTablesWithDirectAndInferredDerivation() {
    String chatMessage = "type:java:com.example.demo.domain.ChatMessage";
    EdgeFact direct = edge("maps_to", chatMessage, "table:postgres:public.chat_message");
    assertThat(direct.derivation()).isEqualTo("direct");
    assertThat(direct.attributes()).containsEntry("via", "table_annotation");
    assertThat(direct.evidence().get(0).path())
        .isEqualTo("src/main/java/com/example/demo/domain/ChatMessage.java");
    assertValidSpan("spring-demo", direct.evidence().get(0));

    String auditLog = "type:java:com.example.demo.domain.AuditLog";
    EdgeFact schemaDirect = edge("maps_to", auditLog, "table:postgres:app.audit_log");
    assertThat(schemaDirect.derivation()).isEqualTo("direct");

    String radar = "type:java:com.example.demo.domain.RadarConfig";
    EdgeFact inferred = edge("maps_to", radar, "table:postgres:public.radar_config");
    assertThat(inferred.derivation()).isEqualTo("inferred");
    assertThat(inferred.confidence()).isEqualTo("medium");
    assertThat(inferred.heuristicId()).isEqualTo("spring-naming-to-table");
    assertThat(inferred.heuristicVersion()).isEqualTo("1");
    assertThat(inferred.attributes()).containsEntry("via", "naming_strategy");
  }

  @Test
  void extractsHierarchyResolvedAndUnresolved() {
    EdgeFact chatExtends =
        edge(
            "extends",
            "type:java:com.example.demo.domain.ChatMessage",
            "type:java:com.example.demo.model.BaseEntity");
    assertThat(chatExtends.derivation()).isEqualTo("resolved");

    EdgeFact controllerExtends =
        edge(
            "extends",
            CONTROLLER_KEY,
            "type:java:com.example.demo.web.BaseController");
    assertThat(controllerExtends.derivation()).isEqualTo("resolved");

    EdgeFact controllerImplements =
        edge(
            "implements",
            CONTROLLER_KEY,
            "type:java:com.example.demo.model.Printable");
    assertThat(controllerImplements.derivation()).isEqualTo("resolved");

    EdgeFact recordImplements =
        edge(
            "implements",
            "type:java:com.example.demo.model.ChatSummary",
            "type:java:com.example.demo.model.Printable");
    assertThat(recordImplements.derivation()).isEqualTo("resolved");

    String repository = "type:java:com.example.demo.repository.ChatRepository";
    String jpaKey =
        KeyFactory.unresolvedKey(
            "java", "symbol_not_found", "org.springframework.data.jpa.repository.JpaRepository");
    EdgeFact repositoryExtends = edge("extends", repository, jpaKey);
    assertThat(repositoryExtends.derivation()).isEqualTo("direct");
    NodeFact jpa = nodes.get(jpaKey);
    assertThat(jpa.kind()).isEqualTo("unresolved");
    assertThat(jpa.name()).isEqualTo("JpaRepository");
    assertThat(jpa.qualifiedName()).isEqualTo("org.springframework.data.jpa.repository.JpaRepository");
    assertThat(jpa.metadata())
        .containsEntry("reason", "symbol_not_found")
        .containsEntry("hint", "JpaRepository<ChatMessage,Long>")
        .containsEntry("expectedKind", "type");
  }

  @Test
  void extractsDependencyInjectionResolvedAndUnresolvedWithEvidence() {
    String auditService = "type:java:com.example.demo.service.AuditService";
    String chatService = "type:java:com.example.demo.service.ChatService";
    String clockKey = KeyFactory.unresolvedKey("java", "symbol_not_found", "java.time.Clock");
    String jdbcKey =
        KeyFactory.unresolvedKey(
            "java", "symbol_not_found", "org.springframework.jdbc.core.simple.JdbcClient");

    EdgeFact auditToClock = edge("depends_on", auditService, clockKey);
    assertThat(auditToClock.derivation()).isEqualTo("direct");
    assertThat(auditToClock.attributes()).containsEntry("mechanism", "injection");
    assertThat(auditToClock.evidence()).hasSize(2);
    NodeFact clock = nodes.get(clockKey);
    assertThat(clock.name()).isEqualTo("Clock");
    assertThat(clock.metadata())
        .containsEntry("reason", "symbol_not_found")
        .containsEntry("hint", "Clock")
        .containsEntry("expectedKind", "type");

    EdgeFact serviceToRepository =
        edge(
            "depends_on",
            chatService,
            "type:java:com.example.demo.repository.ChatRepository");
    assertThat(serviceToRepository.derivation()).isEqualTo("resolved");
    assertThat(serviceToRepository.evidence()).hasSize(2);

    edge("depends_on", chatService, "type:java:com.example.demo.service.AuditService");
    EdgeFact serviceToJdbc = edge("depends_on", chatService, jdbcKey);
    assertThat(serviceToJdbc.evidence()).hasSize(2);

    edge("depends_on", CONTROLLER_KEY, "type:java:com.example.demo.service.ChatService");
    edge("depends_on", CONTROLLER_KEY, "type:java:com.example.demo.service.AuditService");
    EdgeFact controllerToJdbc = edge("depends_on", CONTROLLER_KEY, jdbcKey);
    assertThat(controllerToJdbc.evidence()).hasSize(1);

    NodeFact jdbc = nodes.get(jdbcKey);
    assertThat(jdbc.kind()).isEqualTo("unresolved");
    assertThat(jdbc.name()).isEqualTo("JdbcClient");
    assertThat(jdbc.evidence()).hasSize(3);

    assertThat(artifact.nodes().stream().filter(n -> "unresolved".equals(n.kind())).count())
        .isEqualTo(3);
    assertThat(nodes.values()).noneMatch(n -> "String".equals(n.name()));
  }

  @Test
  void everyEvidenceHasRelativePathValidSpanAndKnownSourceType() {
    Map<String, List<String>> fileLines = new TreeMap<>();
    for (NodeFact node : artifact.nodes()) {
      for (Evidence evidence : node.evidence()) assertValidEvidence(fileLines, evidence);
    }
    for (EdgeFact edge : artifact.edges()) {
      for (Evidence evidence : edge.evidence()) assertValidEvidence(fileLines, evidence);
    }
    for (DiagnosticFact diagnostic : artifact.diagnostics()) {
      assertThat(diagnostic.code()).matches("^[A-Z][A-Z0-9_]+$");
    }
  }

  private void assertEndpoint(
      String method, String path, String ownerFqn, String functionName, String paramTypes) {
    String endpointKey = KeyFactory.endpointKey(method, path);
    NodeFact endpoint = nodes.get(endpointKey);
    assertThat(endpoint).as("endpoint %s", endpointKey).isNotNull();
    assertThat(endpoint.name()).isEqualTo(method + " " + path);
    assertThat(endpoint.metadata())
        .containsEntry("httpMethod", method)
        .containsEntry("path", path);
    assertThat(endpoint.evidence())
        .anyMatch(
            e ->
                e.path().equals("src/main/java/com/example/demo/web/ChatController.java")
                    && e.sourceType().equals("code"));
    String functionKey = KeyFactory.functionKey(ownerFqn, functionName, paramTypes);
    EdgeFact handledBy = edge("handled_by", endpointKey, functionKey);
    assertThat(handledBy.fromKey()).isEqualTo(endpointKey);
    assertThat(handledBy.toKey()).isEqualTo(functionKey);
  }

  private NodeFact node(String key) {
    NodeFact node = nodes.get(key);
    assertThat(node).as("nó %s", key).isNotNull();
    return node;
  }

  private NodeFact typeNode(String fqn) {
    return node(KeyFactory.typeKey(fqn));
  }

  private NodeFact function(String ownerFqn, String name, String paramTypes) {
    return node(KeyFactory.functionKey(ownerFqn, name, paramTypes));
  }

  private EdgeFact edge(String kind, String fromKey, String toKey) {
    List<EdgeFact> matches = new ArrayList<>();
    for (EdgeFact edge : artifact.edges()) {
      if (edge.kind().equals(kind)
          && edge.fromKey().equals(fromKey)
          && edge.toKey().equals(toKey)) {
        matches.add(edge);
      }
    }
    assertThat(matches).as("relação %s %s -> %s", kind, fromKey, toKey).hasSize(1);
    return matches.get(0);
  }

  private static void assertEvidenceSorted(List<Evidence> evidence) {
    Comparator<Evidence> comparator =
        Comparator.comparing(Evidence::path)
            .thenComparingInt(Evidence::startLine)
            .thenComparingInt(Evidence::startCol)
            .thenComparingInt(Evidence::endLine)
            .thenComparingInt(Evidence::endCol)
            .thenComparing(Evidence::sourceType);
    assertThat(evidence).isSortedAccordingTo(comparator);
  }

  private void assertValidEvidence(Map<String, List<String>> fileLines, Evidence evidence) {
    assertThat(evidence.path()).doesNotStartWith("/").doesNotContain("..").doesNotContain("\\");
    assertThat(evidence.startLine()).isGreaterThanOrEqualTo(1);
    assertThat(evidence.startCol()).isGreaterThanOrEqualTo(1);
    assertThat(evidence.endLine()).isGreaterThanOrEqualTo(evidence.startLine());
    assertThat(evidence.sourceType()).isIn("code", "config", "migration", "manifest");
    assertValidSpan("spring-demo", evidence, fileLines);
  }

  private static void assertValidSpan(String fixture, Evidence evidence) {
    assertValidSpan(fixture, evidence, new TreeMap<>());
  }

  private static void assertValidSpan(
      String fixture, Evidence evidence, Map<String, List<String>> cache) {
    List<String> lines =
        cache.computeIfAbsent(
            evidence.path(),
            path -> {
              try {
                return Files.readAllLines(TestFixtures.path(fixture).resolve(path));
              } catch (IOException e) {
                throw new IllegalStateException("Evidência aponta arquivo inexistente: " + path, e);
              }
            });
    assertThat(evidence.startLine()).isBetween(1, lines.size());
    assertThat(evidence.endLine()).isBetween(evidence.startLine(), lines.size());
    int startLineLength = lines.get(evidence.startLine() - 1).length();
    if (evidence.startCol() > Math.max(1, startLineLength)) {
      assertThat(evidence.startCol()).as("coluna inicial").isLessThanOrEqualTo(startLineLength + 1);
    }
  }
}
