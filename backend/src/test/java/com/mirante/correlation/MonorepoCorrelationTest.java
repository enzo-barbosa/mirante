package com.mirante.correlation;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.contract.SchemaCheck;
import com.mirante.flow.FlowBuilder;
import com.mirante.model.ModelArtifact;
import com.mirante.model.ModelNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

/** Executa os workers reais sobre um snapshot do próprio Mirante e correlaciona backend+frontend. */
class MonorepoCorrelationTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final Path REPO_ROOT = Path.of("..").toAbsolutePath().normalize();
  private static final Path JAVA_WORKER_JAR =
      Path.of("..", "workers", "java", "target", "mirante-java-worker.jar");
  private static final Path TS_WORKER_CLI =
      Path.of("..", "workers", "ts", "dist", "cli.js");

  @TempDir Path tempDir;

  @Test
  void analyzesSelfRepositoryWithBackendAndFrontendModules() throws Exception {
    assertThat(JAVA_WORKER_JAR).isRegularFile();
    assertThat(TS_WORKER_CLI).isRegularFile();

    Path snapshot = tempDir.resolve("snapshot");
    copy("backend/pom.xml", snapshot);
    copyDirectory("backend/src/main", snapshot);
    copy("workers/java/pom.xml", snapshot);
    copyDirectory("workers/java/src/main", snapshot);
    copy("frontend/package.json", snapshot);
    copy("frontend/tsconfig.json", snapshot);
    copyDirectory("frontend/src", snapshot);
    copy("workers/ts/package.json", snapshot);
    copy("workers/ts/tsconfig.json", snapshot);
    copyDirectory("workers/ts/src", snapshot);

    Path javaFactsPath = tempDir.resolve("java-facts.json");
    run(
        List.of(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-jar",
            JAVA_WORKER_JAR.toString(),
            "--root",
            snapshot.toString(),
            "--output",
            javaFactsPath.toString()));
    Path tsFactsPath = tempDir.resolve("ts-facts.json");
    run(
        List.of(
            "node",
            TS_WORKER_CLI.toString(),
            "--root",
            snapshot.toString(),
            "--output",
            tsFactsPath.toString()));

    FactsArtifact javaFacts = MAPPER.readValue(Files.readString(javaFactsPath), FactsArtifact.class);
    FactsArtifact tsFacts = MAPPER.readValue(Files.readString(tsFactsPath), FactsArtifact.class);
    FactsValidator.validate(javaFacts);
    FactsValidator.validate(tsFacts);
    ModelArtifact model =
        new ModelCorrelationService(new FlowBuilder()).correlate(List.of(javaFacts, tsFacts));

    assertThat(
            SchemaCheck.model()
                .validate(MAPPER.readTree(MAPPER.writeValueAsString(model))))
        .isEmpty();

    Map<String, ModelNode> nodes = new TreeMap<>();
    for (ModelNode node : model.nodes()) nodes.put(node.key(), node);
    assertThat(nodes)
        .containsKeys(
            "module:maven:com.mirante:mirante-backend",
            "module:maven:com.mirante:mirante-java-worker",
            "module:frontend:mirante-frontend",
            "module:frontend:mirante-ts-worker");
    assertThat(nodes.get("module:maven:com.mirante:mirante-backend").layer())
        .isEqualTo("backend.module");
    assertThat(nodes.get("module:frontend:mirante-frontend").layer())
        .isEqualTo("frontend.module");
    assertThat(nodes)
        .containsKey("type:java:com.mirante.ai.AiController");
    assertThat(nodes.keySet()).anyMatch(key -> key.startsWith("endpoint:http:"));
    assertThat(nodes.keySet())
        .anyMatch(key -> key.startsWith("ui_component:ts:frontend/src/"));
    assertThat(model.evidence())
        .allSatisfy(
            evidence -> {
              assertThat(evidence.path()).doesNotStartWith("/");
              assertThat(evidence.path()).doesNotContain("..");
            });
    assertThat(model.coverage().metrics())
        .containsEntry("model.findings", model.findings().size())
        .containsEntry("model.nodes", model.nodes().size());
  }

  private void copy(String relative, Path snapshot) throws Exception {
    Path source = REPO_ROOT.resolve(relative);
    Path target = snapshot.resolve(relative);
    Files.createDirectories(target.getParent());
    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
  }

  private void copyDirectory(String relative, Path snapshot) throws Exception {
    Path source = REPO_ROOT.resolve(relative);
    Path target = snapshot.resolve(relative);
    try (Stream<Path> walk = Files.walk(source)) {
      for (Path path : walk.filter(Files::isRegularFile).toList()) {
        Path destination = target.resolve(source.relativize(path));
        Files.createDirectories(destination.getParent());
        Files.copy(path, destination, StandardCopyOption.REPLACE_EXISTING);
      }
    }
  }

  private static void run(List<String> command) throws Exception {
    Process process =
        new ProcessBuilder(command).redirectErrorStream(true).start();
    String output =
        new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    int exit = process.waitFor();
    assertThat(exit).as("worker command %s: %s", command, output).isZero();
  }
}
