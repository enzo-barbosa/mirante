package com.mirante.worker.java;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.worker.java.facts.DiagnosticFact;
import com.mirante.worker.java.facts.EdgeFact;
import com.mirante.worker.java.facts.FactsArtifact;
import com.mirante.worker.java.facts.KeyFactory;
import com.mirante.worker.java.facts.NodeFact;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NegativeExtractionTest {

  private final FactsArtifact artifact = TestFixtures.extract("negative-cases");
  private final Map<String, NodeFact> nodes = TestFixtures.nodes(artifact);
  private final Map<String, EdgeFact> edges = TestFixtures.edges(artifact);

  @Test
  void validNegativeFixtureStillValidatesAgainstSchema() {
    assertThat(SchemaValidator.facts().validate(TestFixtures.json(artifact))).isEmpty();
  }

  @Test
  void unresolvedEndpointPathsAndMethodsBecomeDiagnosticsNeverInventedEndpoints() {
    assertThat(nodes).containsKey("endpoint:http:GET:/api/ok");
    assertThat(nodes).containsKey("endpoint:http:GET:/api/mixed");
    assertThat(nodes).containsKey("endpoint:http:GET:/api/good-method");
    assertThat(nodes).doesNotContainKeys(
        "endpoint:http:GET:/api/dyn",
        "endpoint:http:GET:/api/other",
        "endpoint:http:GET:/api/bad-method",
        "endpoint:http:POST:/api/bad-method",
        "endpoint:http:POST:/conflict-base/x");
    assertThat(nodes.keySet()).noneMatch(k -> k.contains("conflict-base"));

    List<DiagnosticFact> pathDiagnostics = diagnostics("ENDPOINT_PATH_UNRESOLVED");
    assertThat(pathDiagnostics).hasSize(2);
    assertThat(pathDiagnostics)
        .anySatisfy(
            d -> {
              assertThat(d.details()).containsEntry("annotation", "GetMapping");
              assertThat(d.details().get("hints")).isEqualTo(List.of("DYN"));
              assertThat(d.path()).isEqualTo("src/main/java/com/example/neg/DynamicController.java");
            })
        .anySatisfy(
            d -> assertThat(d.details().get("hints")).isEqualTo(List.of("OTHER")));

    DiagnosticFact methodDiagnostic = diagnostics("ENDPOINT_METHOD_UNRESOLVED").get(0);
    assertThat(methodDiagnostic.details().get("hints")).isEqualTo(List.of("HttpMethod.GET"));
    assertThat(methodDiagnostic.path())
        .isEqualTo("src/main/java/com/example/neg/DynamicController.java");

    DiagnosticFact conflict = diagnostics("ENDPOINT_METHOD_CONFLICT").get(0);
    assertThat(conflict.details())
        .containsEntry("type", "com.example.neg.ConflictController")
        .containsEntry("annotation", "PostMapping");
    assertThat(conflict.details().get("classMethods")).isEqualTo(List.of("GET"));
    assertThat(conflict.details().get("methodMethods")).isEqualTo(List.of("POST"));
  }

  @Test
  void entityWithoutTableOrWithDynamicNameBecomesDiagnostic() {
    assertThat(diagnostics("ENTITY_TABLE_NOT_FOUND")).hasSize(2);
    assertThat(diagnostics("ENTITY_TABLE_NOT_FOUND"))
        .anySatisfy(
            d ->
                assertThat(d.details())
                    .containsEntry("entity", "com.example.neg.GhostEntity")
                    .containsEntry("table", "ghost_entity")
                    .containsEntry("via", "naming_strategy"))
        .anySatisfy(
            d -> {
              assertThat(d.details())
                  .containsEntry("entity", "com.example.neg.ExplicitMissingEntity")
                  .containsEntry("table", "missing_table")
                  .containsEntry("via", "table_annotation");
              assertThat(d.path())
                  .isEqualTo("src/main/java/com/example/neg/ExplicitMissingEntity.java");
            });
    DiagnosticFact unresolved = diagnostics("ENTITY_TABLE_UNRESOLVED").get(0);
    assertThat(unresolved.details())
        .containsEntry("entity", "com.example.neg.DynamicTableEntity")
        .containsEntry("attribute", "name");
    assertThat(unresolved.details().get("hints")).isEqualTo(List.of("TABLE_NAME"));

    String knownEntity = "type:java:com.example.neg.KnownEntity";
    EdgeFact mapping = edge("maps_to", knownEntity, "table:postgres:public.known_table");
    assertThat(mapping.derivation()).isEqualTo("direct");
    assertThat(mapping.attributes()).containsEntry("via", "table_annotation");
    assertThat(artifact.edges().stream().filter(e -> "maps_to".equals(e.kind())).count()).isEqualTo(1);
    assertThat(nodes.keySet().stream().filter(k -> k.startsWith("table:postgres:")).toList())
        .containsExactly("table:postgres:public.known_table");
  }

  @Test
  void parseErrorBecomesDiagnosticAndSkipsOnlyBrokenFile() {
    DiagnosticFact parseError = diagnostics("JAVA_PARSE_ERROR").get(0);
    assertThat(parseError.path()).isEqualTo("src/main/java/com/example/neg/Broken.java");
    assertThat(parseError.severity()).isEqualTo("warning");
    assertThat(parseError.startLine()).isNotNull();
    assertThat(nodes).doesNotContainKey("type:java:com.example.neg.Broken");
    assertThat(nodes).containsKey("type:java:com.example.neg.KnownEntity");
  }

  @Test
  void ambiguousAndUnknownSuperTypesPointToUnresolvedNodes() {
    String ambiguous = "type:java:com.example.neg.Ambiguous";
    NodeFact ambiguousUnresolved =
        artifact.edges().stream()
            .filter(e -> e.kind().equals("extends") && e.fromKey().equals(ambiguous))
            .map(e -> nodes.get(e.toKey()))
            .findFirst()
            .orElseThrow();
    assertThat(ambiguousUnresolved.kind()).isEqualTo("unresolved");
    assertThat(ambiguousUnresolved.name()).isEqualTo("Thing");
    assertThat(ambiguousUnresolved.qualifiedName()).isNull();
    assertThat(ambiguousUnresolved.metadata())
        .containsEntry("reason", "ambiguous")
        .containsEntry("hint", "Thing")
        .containsEntry("expectedKind", "type");

    String external = "type:java:com.example.neg.ExternalSuper";
    String missingKey =
        KeyFactory.unresolvedKey("java", "symbol_not_found", "MissingBase");
    EdgeFact externalEdge = edge("extends", external, missingKey);
    assertThat(externalEdge.derivation()).isEqualTo("direct");
    NodeFact missing = nodes.get(missingKey);
    assertThat(missing.name()).isEqualTo("MissingBase");
    assertThat(missing.metadata()).containsEntry("reason", "symbol_not_found");
    assertThat(externalEdge.evidence().get(0).path())
        .isEqualTo("src/main/java/com/example/neg/ExternalSuper.java");
  }

  private List<DiagnosticFact> diagnostics(String code) {
    List<DiagnosticFact> matches =
        artifact.diagnostics().stream().filter(d -> d.code().equals(code)).toList();
    assertThat(matches).as("diagnósticos %s", code).isNotEmpty();
    return matches;
  }

  private EdgeFact edge(String kind, String fromKey, String toKey) {
    return edges.values().stream()
        .filter(
            e ->
                e.kind().equals(kind)
                    && e.fromKey().equals(fromKey)
                    && e.toKey().equals(toKey))
        .findFirst()
        .orElseThrow(() -> new AssertionError("Relação ausente: " + kind + " " + fromKey + " -> " + toKey));
  }
}
