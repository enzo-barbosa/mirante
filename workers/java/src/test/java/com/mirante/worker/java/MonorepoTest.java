package com.mirante.worker.java;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.worker.java.extract.ModuleReader;
import com.mirante.worker.java.facts.EdgeFact;
import com.mirante.worker.java.facts.FactsArtifact;
import com.mirante.worker.java.facts.NodeFact;
import com.mirante.worker.java.facts.RuleFacts;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MonorepoTest {

  private final FactsArtifact artifact = TestFixtures.extract("monorepo-demo");
  private final Map<String, NodeFact> nodes = TestFixtures.nodes(artifact);
  private final Map<String, EdgeFact> edges = TestFixtures.edges(artifact);

  @Test
  void discoversNestedMavenModulesAndResolvesCrossModuleCallsWithRelativePaths() {
    assertThat(SchemaValidator.facts().validate(TestFixtures.json(artifact))).isEmpty();
    assertThat(FactsJson.toJson(TestFixtures.extract("monorepo-demo")))
        .isEqualTo(FactsJson.toJson(artifact));
    assertThat(artifact.diagnostics()).isEmpty();

    NodeFact parent = nodes.get("module:maven:com.example.mono:mono-parent");
    assertThat(parent).isNotNull();
    assertThat(parent.evidence().get(0).path()).isEqualTo("backend/pom.xml");
    NodeFact core = nodes.get("module:maven:com.example.mono:mono-core");
    assertThat(core).isNotNull();
    assertThat(core.evidence().get(0).path()).isEqualTo("backend/core/pom.xml");
    NodeFact web = nodes.get("module:maven:com.example.mono:mono-web");
    assertThat(web).isNotNull();
    assertThat(web.evidence().get(0).path()).isEqualTo("backend/web/pom.xml");

    NodeFact service = nodes.get("type:java:com.example.mono.core.CoreService");
    assertThat(service.moduleKey()).isEqualTo(core.key());
    assertThat(service.evidence().get(0).path())
        .isEqualTo("backend/core/src/main/java/com/example/mono/core/CoreService.java");

    NodeFact controller = nodes.get("type:java:com.example.mono.web.WebController");
    assertThat(controller.moduleKey()).isEqualTo(web.key());
    assertThat(controller.evidence().get(0).path())
        .isEqualTo("backend/web/src/main/java/com/example/mono/web/WebController.java");

    NodeFact endpoint = nodes.get("endpoint:http:GET:/api/mono");
    assertThat(endpoint.moduleKey()).isEqualTo(web.key());

    NodeFact table = nodes.get("table:postgres:public.mono_items");
    assertThat(table.moduleKey()).isEqualTo(web.key());
    assertThat(table.evidence().get(0).path())
        .isEqualTo("backend/web/src/main/resources/db/migration/V1__init.sql");

    String caller =
        "function:java:com.example.mono.web.WebController#get()";
    String callee = "function:java:com.example.mono.core.CoreService#value()";
    assertThat(
            edges.values().stream()
                .filter(
                    edge ->
                        caller.equals(edge.fromKey())
                            && callee.equals(edge.toKey())
                            && "calls".equals(edge.kind()))
                .toList())
        .hasSize(1)
        .allSatisfy(edge -> assertThat(edge.derivation()).isEqualTo("resolved"));

    assertThat(artifact.ruleFacts().config())
        .singleElement()
        .satisfies(
            config -> {
              assertThat(config.key()).isEqualTo("spring.jpa.open-in-view");
              assertThat(config.evidence().path())
                  .isEqualTo("backend/web/src/main/resources/application.yml");
            });
    assertThat(artifact.ruleFacts().callSites())
        .filteredOn(site -> caller.equals(site.callerKey()) && callee.equals(site.targetKey()))
        .singleElement()
        .satisfies(
            site ->
                assertThat(site.evidence().path())
                    .isEqualTo(
                        "backend/web/src/main/java/com/example/mono/web/WebController.java"));
  }

  @Test
  void skipsDuplicateCoordinatesAndTestFixturePoms(@TempDir Path tempDir) throws Exception {
    writePom(tempDir.resolve("a"), "dup");
    writePom(tempDir.resolve("b"), "dup");
    writePom(tempDir.resolve("src/test/resources/fixtures/ignored"), "ignored");
    Files.createDirectories(tempDir.resolve("a/src/main/java"));
    Files.createDirectories(tempDir.resolve("b/src/main/java"));

    FactsArtifact facts = FactsExtractor.extract(tempDir);

    assertThat(facts.nodes().stream().map(NodeFact::key).filter(k -> k.startsWith("module:maven:")))
        .containsExactly("module:maven:com.example:dup");
    assertThat(facts.diagnostics())
        .filteredOn(d -> d.code().equals("MAVEN_MODULE_DUPLICATE"))
        .singleElement()
        .satisfies(d -> assertThat(d.path()).isEqualTo("b/pom.xml"));
  }

  @Test
  void capsMavenModulesAtConfiguredLimit(@TempDir Path tempDir) throws Exception {
    for (int index = 0; index <= ModuleReader.MAX_MAVEN_MODULES; index++) {
      writePom(tempDir.resolve("m" + String.format("%02d", index)), "m" + index);
      Files.createDirectories(tempDir.resolve("m" + String.format("%02d", index) + "/src/main/java"));
    }

    FactsArtifact facts = FactsExtractor.extract(tempDir);

    assertThat(facts.nodes().stream().filter(n -> n.kind().equals("module")).count())
        .isEqualTo(ModuleReader.MAX_MAVEN_MODULES);
    assertThat(facts.diagnostics())
        .filteredOn(d -> d.code().equals("MAVEN_MODULE_LIMIT_EXCEEDED"))
        .singleElement()
        .satisfies(
            d -> assertThat(d.details()).containsEntry("maxModules", ModuleReader.MAX_MAVEN_MODULES));
  }

  private static void writePom(Path root, String artifactId) throws Exception {
    Files.createDirectories(root);
    Files.writeString(
        root.resolve("pom.xml"),
        "<project><modelVersion>4.0.0</modelVersion><groupId>com.example</groupId>"
            + "<artifactId>"
            + artifactId
            + "</artifactId></project>\n");
  }
}
