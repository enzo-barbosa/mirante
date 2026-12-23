package com.mirante.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.analysis.AnalysisPipelineService;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.AppUserRepository;
import com.mirante.persistence.repository.ProjectRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.support.PostgresTestSupport;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

/** Alinha o gold set ao run sintético real e valida métricas/relatório sem rede ou LLM. */
@SpringBootTest
@ActiveProfiles("test")
class AiGoldSetIntegrationTest {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
  }

  @Autowired AiContextBuilder contextBuilder;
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
  void alignsGoldSetWithSeededRunAndWritesMetadataOnlyReport() throws Exception {
    AiTestSupport.Seed seed =
        AiTestSupport.seedSucceeded(
            users, projects, snapshots, runs, pipeline, storage, jdbc, tempDir.resolve("seed"));
    AiEvaluationSupport.GoldSet goldSet =
        AiEvaluationSupport.loadGoldSet(Path.of(AiEvaluationSupport.DEFAULT_GOLD_SET_RESOURCE));
    Map<String, String> evidencePaths = AiEvaluationSupport.evidencePaths(jdbc, seed.runId());
    List<String> runPaths = evidencePaths.values().stream().sorted().distinct().toList();
    List<AiEvaluationSupport.CaseResult> results = new ArrayList<>();

    for (int index = 0; index < goldSet.cases().size(); index++) {
      AiEvaluationSupport.GoldCase goldCase = goldSet.cases().get(index);
      AiContext context;
      if (goldCase.isQuestion()) {
        assertThat(runPaths)
            .anyMatch(
                path ->
                    AiEvaluationSupport.matchesExpectedPath(
                        path, goldCase.expectedEvidencePaths()));
        context = contextBuilder.build(seed.runId(), "question", null, goldCase.question());
      } else {
        String targetKey = AiEvaluationSupport.resolveTarget(jdbc, seed.runId(), goldCase.kind());
        context = contextBuilder.build(seed.runId(), goldCase.kind(), targetKey, null);
      }
      assertThat(context.evidence()).isNotEmpty();
      if (!goldCase.isQuestion()) {
        assertThat(
                context.evidence().stream().map(AiContext.ContextEvidence::path).toList())
            .anyMatch(
                path ->
                    AiEvaluationSupport.matchesExpectedPath(
                        path, goldCase.expectedEvidencePaths()));
      }
      assertThat(context.manifest().estimatedTokens())
          .isBetween(1, context.manifest().tokenBudget());

      AiContext.ContextEvidence chosen =
          context.evidence().stream()
              .filter(
                  item ->
                      AiEvaluationSupport.matchesExpectedPath(
                          item.path(), goldCase.expectedEvidencePaths()))
              .findFirst()
              .orElse(context.evidence().get(0));
      String quote =
          chosen.lines().stream()
              .map(AiContext.EvidenceLine::text)
              .filter(line -> !line.isBlank())
              .findFirst()
              .orElseThrow();

      List<Map<String, Object>> claims = new ArrayList<>();
      claims.add(
          Map.of(
              "text",
              "Afirmação simulada.",
              "citations",
              List.of(Map.of("evidenceId", chosen.id(), "quote", quote))));
      int expectedInvalid = 0;
      int expectedDropped = 0;
      if (index == 0) {
        claims.add(
            Map.of(
                "text",
                "Afirmação sem evidência.",
                "citations",
                List.of(Map.of("evidenceId", "ev-inexistente", "quote", "trecho-inventado"))));
        expectedInvalid = 1;
        expectedDropped = 1;
      }
      Map<String, Object> rawMap = new LinkedHashMap<>();
      rawMap.put("claims", claims);
      JsonNode raw = objectMapper.readTree(objectMapper.writeValueAsString(rawMap));
      Explanation explanation =
          validator.validate(
              context,
              new Explanation.ModelInfo("fake-provider", "fake-model"),
              goldCase.isQuestion()
                  ? AiPrompts.QUESTION_PROMPT_VERSION
                  : Explanation.PROMPT_VERSION,
              raw);

      assertThat(explanation.status()).isEqualTo(goldCase.expectedStatus());
      AiEvaluationSupport.GapCounts gaps =
          AiEvaluationSupport.parseGaps(explanation.gaps());
      assertThat(gaps.invalidCitations()).isEqualTo(expectedInvalid);
      assertThat(gaps.droppedClaims()).isEqualTo(expectedDropped);
      List<Explanation.Citation> citations =
          explanation.claims().stream()
              .flatMap(claim -> claim.citations().stream())
              .toList();
      boolean expectedHit =
          AiEvaluationSupport.hitsExpectedEvidence(
              citations.stream().map(Explanation.Citation::evidenceId).toList(),
              evidencePaths,
              goldCase.expectedEvidencePaths());
      results.add(
          new AiEvaluationSupport.CaseResult(
              goldCase.id(),
              goldCase.kind(),
              explanation.status(),
              goldCase.expectedStatus(),
              explanation.claims().size(),
              citations.size(),
              citations.size(),
              0,
              gaps.invalidCitations(),
              gaps.droppedClaims(),
              0,
              0,
              1,
              0,
              expectedHit,
              10,
              5,
              15,
              20,
              1,
              List.of()));
    }

    AiEvaluationSupport.Report report =
        AiEvaluationSupport.aggregate(
            goldSet, "fake-provider", "fake-model", results, List.of());

    assertThat(report.reportVersion()).isEqualTo(AiEvaluationSupport.REPORT_VERSION);
    assertThat(report.goldSet()).isEqualTo("rule-facts-demo-v1");
    assertThat(report.provider()).isEqualTo("fake-provider");
    assertThat(report.model()).isEqualTo("fake-model");
    assertThat(report.targetPromptVersion()).isEqualTo(Explanation.PROMPT_VERSION);
    assertThat(report.questionPromptVersion()).isEqualTo(AiPrompts.QUESTION_PROMPT_VERSION);
    assertThat(report.casesTotal()).isEqualTo(goldSet.cases().size());
    assertThat(report.casesAnswered()).isEqualTo(goldSet.cases().size());
    assertThat(report.casesInsufficientEvidence()).isZero();
    assertThat(report.totalClaims()).isEqualTo(goldSet.cases().size());
    assertThat(report.totalCitations()).isEqualTo(goldSet.cases().size());
    assertThat(report.validCitations()).isEqualTo(goldSet.cases().size());
    assertThat(report.discardedInvalidCitations()).isEqualTo(1);
    assertThat(report.discardedClaims()).isEqualTo(1);
    assertThat(report.claimsWithoutCitations()).isZero();
    assertThat(report.nonexistentEvidenceIds()).isZero();
    assertThat(report.citationValidityRate()).isEqualTo(0.8333);
    int expectedHits =
        (int) results.stream().filter(AiEvaluationSupport.CaseResult::expectedEvidenceHit).count();
    assertThat(expectedHits).isGreaterThanOrEqualTo(3);
    assertThat(report.expectedEvidenceHits()).isEqualTo(expectedHits);
    assertThat(report.totalTokens()).isEqualTo(15L * goldSet.cases().size());
    assertThat(report.costMicros()).isEqualTo(20L * goldSet.cases().size());
    assertThat(report.failures()).isEmpty();

    Path reportPath = tempDir.resolve("ai-eval-report.json");
    AiEvaluationSupport.writeReport(reportPath, report, objectMapper);
    String reportText = Files.readString(reportPath);
    JsonNode json = objectMapper.readTree(reportText);
    assertThat(json.path("reportVersion").asInt()).isEqualTo(1);
    assertThat(json.path("provider").asString()).isEqualTo("fake-provider");
    assertThat(json.path("cases")).hasSize(goldSet.cases().size());
    assertThat(json.path("cases").get(0).path("discardedInvalidCitations").asInt())
        .isEqualTo(1);
    assertThat(json.path("citationValidityRate").asDouble()).isEqualTo(0.8333);
    assertThat(reportText)
        .doesNotContain("Afirmação simulada.")
        .doesNotContain("ev-inexistente")
        .doesNotContain("trecho-inventado")
        .doesNotContain(goldSet.cases().get(3).question())
        .doesNotContain("public class");
  }
}
