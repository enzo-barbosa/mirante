package com.mirante.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mirante.analysis.AnalysisPipelineService;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.entity.AppUser;
import com.mirante.persistence.entity.Project;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.AppUserRepository;
import com.mirante.persistence.repository.ProjectRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.support.PostgresTestSupport;
import com.mirante.support.RuleFactsDemo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@ActiveProfiles("test")
class AiContextIntegrationTest {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
  }

  @Autowired AiContextBuilder builder;
  @Autowired ExplanationValidator validator;
  @Autowired AppUserRepository users;
  @Autowired ProjectRepository projects;
  @Autowired SnapshotRepository snapshots;
  @Autowired AnalysisRunRepository runs;
  @Autowired AnalysisPipelineService pipeline;
  @Autowired ArtifactStorage storage;
  @Autowired JdbcClient jdbc;
  @Autowired ObjectMapper objectMapper;

  @TempDir Path tempDir;

  @Test
  void buildsContextsFromPersistedRunAndValidatesGroundedExplanation() throws Exception {
    Seed seed = seedRun();

    String moduleKey =
        jdbc.sql(
                "SELECT node_key FROM node WHERE run_id = :runId AND kind = 'module' ORDER BY node_key LIMIT 1")
            .param("runId", seed.runId())
            .query(String.class)
            .single();
    String flowKey =
        jdbc.sql("SELECT flow_key FROM flow WHERE run_id = :runId ORDER BY flow_key LIMIT 1")
            .param("runId", seed.runId())
            .query(String.class)
            .single();
    String findingKey =
        jdbc.sql(
                "SELECT finding_key FROM finding WHERE run_id = :runId ORDER BY rule_id, finding_key LIMIT 1")
            .param("runId", seed.runId())
            .query(String.class)
            .single();

    AiContext module =
        builder.build(seed.runId(), "module", moduleKey, null);
    assertThat(module.kind()).isEqualTo("module");
    assertThat(module.manifest().targetKey()).isEqualTo(moduleKey);
    assertThat(module.manifest().nodeKeys()).contains(moduleKey);
    assertThat(module.nodes()).isNotEmpty();
    assertThat(module.edges()).isNotEmpty();
    assertThat(module.evidence()).isNotEmpty();
    assertThat(module.manifest().estimatedTokens())
        .isPositive()
        .isLessThanOrEqualTo(module.manifest().tokenBudget());
    assertThat(module.evidence().size()).isLessThanOrEqualTo(AiContextBuilder.MAX_EVIDENCE);
    assertThat(objectMapper.writeValueAsString(builder.build(seed.runId(), "module", moduleKey, null)))
        .isEqualTo(objectMapper.writeValueAsString(module));

    AiContext flow = builder.build(seed.runId(), "flow", flowKey, null);
    assertThat(flow.manifest().flowKeys()).contains(flowKey);
    assertThat(flow.flows()).isNotEmpty();
    assertThat(flow.flows().get(0).steps()).isNotEmpty();
    assertThat(flow.evidence()).isNotEmpty();

    AiContext finding = builder.build(seed.runId(), "finding", findingKey, null);
    assertThat(finding.manifest().findingKeys()).containsExactly(findingKey);
    assertThat(finding.findings()).hasSize(1);
    assertThat(finding.findings().get(0).key()).isEqualTo(findingKey);
    assertThat(finding.evidence()).isNotEmpty();
    assertThat(finding.manifest().evidenceIds()).isNotEmpty();

    AiContext question =
        builder.build(seed.runId(), "question", null, "O que o sistema faz?");
    assertThat(question.kind()).isEqualTo("question");
    assertThat(question.targetKey()).isNull();
    assertThat(question.question()).isEqualTo("O que o sistema faz?");
    assertThat(question.manifest().nodeKeys()).contains(moduleKey);
    assertThat(question.findings()).isNotEmpty();
    assertThat(question.manifest().estimatedTokens())
        .isLessThanOrEqualTo(question.manifest().tokenBudget());

    AiContext.ContextEvidence evidence = module.evidence().get(0);
    String quote =
        evidence.lines().stream()
            .map(AiContext.EvidenceLine::text)
            .filter(line -> !line.isBlank() && !line.contains("[REDACTADO]"))
            .findFirst()
            .orElseThrow();
    Map<String, Object> raw =
        Map.of(
            "claims",
            List.of(
                Map.of(
                    "text",
                    "Afirmação ancorada no trecho.",
                    "citations",
                    List.of(Map.of("evidenceId", evidence.id(), "quote", quote)))));
    JsonNode rawJson = objectMapper.readTree(objectMapper.writeValueAsString(raw));
    Explanation explanation =
        validator.validate(
            module, new Explanation.ModelInfo("fake-provider", "fake-model"), "v1", rawJson);
    assertThat(explanation.status()).isEqualTo("answered");
    assertThat(explanation.claims()).hasSize(1);
    assertThat(explanation.contextManifest()).isEqualTo(module.manifest());

    assertThatThrownBy(() -> builder.build(seed.runId(), "module", "module:missing", null))
        .isInstanceOf(AiContextException.class)
        .extracting(e -> ((AiContextException) e).code())
        .isEqualTo("MODULE_NOT_FOUND");
    assertThatThrownBy(() -> builder.build(seed.runId(), "flow", "flow:missing", null))
        .isInstanceOf(AiContextException.class)
        .extracting(e -> ((AiContextException) e).code())
        .isEqualTo("FLOW_NOT_FOUND");
    assertThatThrownBy(() -> builder.build(seed.runId(), "finding", "missing", null))
        .isInstanceOf(AiContextException.class)
        .extracting(e -> ((AiContextException) e).code())
        .isEqualTo("FINDING_NOT_FOUND");
    assertThatThrownBy(() -> builder.build(UUID.randomUUID(), "question", null, "Pergunta?"))
        .isInstanceOf(AiContextException.class)
        .extracting(e -> ((AiContextException) e).code())
        .isEqualTo("RUN_NOT_FOUND");

    deleteTree(storage.root().resolve("snapshots").resolve(seed.snapshotId().toString()));
    AiContext withoutSources = builder.build(seed.runId(), "module", moduleKey, null);
    assertThat(withoutSources.evidence()).isEmpty();
    assertThat(withoutSources.manifest().omittedEvidence()).isPositive();
    assertThat(withoutSources.gaps()).anyMatch(g -> g.contains("evidência(s) omitida(s)"));
  }

  private Seed seedRun() throws Exception {
    Instant now = Instant.now();
    UUID userId = UUID.randomUUID();
    UUID projectId = UUID.randomUUID();
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    String email = "ai-owner-" + userId + "@example.com";
    users.save(new AppUser(userId, email, "Owner", "local:" + email, now));
    projects.save(new Project(projectId, userId, "Rules", now));
    snapshots.save(
        new Snapshot(
            snapshotId,
            projectId,
            "zip",
            "fixture:rule-facts-demo",
            "content-" + snapshotId,
            "hash-" + snapshotId,
            "ready",
            "snapshots/" + snapshotId,
            now,
            now));
    runs.save(new AnalysisRun(runId, snapshotId, now));
    String factsJson = RuleFactsDemo.factsJson(tempDir.resolve("facts.json"));
    assertThat(pipeline.run(runId, factsJson).success()).isTrue();

    Path snapshotDir = storage.root().resolve("snapshots").resolve(snapshotId.toString());
    Files.createDirectories(snapshotDir);
    List<String> paths =
        jdbc.sql("SELECT DISTINCT path FROM evidence WHERE run_id = :runId ORDER BY path")
            .param("runId", runId)
            .query(String.class)
            .list();
    StringBuilder lines = new StringBuilder();
    for (int line = 1; line <= 200; line++) lines.append("linha ").append(line).append('\n');
    for (String relative : paths) {
      Path file = snapshotDir.resolve(relative);
      Files.createDirectories(file.getParent());
      Files.writeString(file, lines.toString(), StandardCharsets.UTF_8);
    }
    return new Seed(snapshotId, runId);
  }

  private static void deleteTree(Path root) throws Exception {
    if (!Files.exists(root)) return;
    try (Stream<Path> walk = Files.walk(root)) {
      for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(path);
      }
    }
  }

  private record Seed(UUID snapshotId, UUID runId) {}
}
