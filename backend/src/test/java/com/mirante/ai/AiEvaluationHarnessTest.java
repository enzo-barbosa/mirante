package com.mirante.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.analysis.AnalysisPipelineService;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.AppUserRepository;
import com.mirante.persistence.repository.ProjectRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.support.PostgresTestSupport;
import com.mirante.support.RuleFactsDemo;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Harness opt-in de avaliação real da IA: tag {@code ai-eval}, excluída do Surefire padrão e do
 * gate/CI; executada apenas por {@code MIRANTE_AI_EVAL=1 ./scripts/eval-ai.sh}.
 */
@Tag("ai-eval")
@EnabledIfEnvironmentVariable(named = "MIRANTE_AI_EVAL", matches = "1")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(AiEvaluationHarnessTest.RecordingProviderConfig.class)
class AiEvaluationHarnessTest {

  @TestConfiguration
  static class RecordingProviderConfig {
    @Bean
    @Primary
    RecordingProvider recordingProvider(OpenAiCompatibleClient delegate) {
      return new RecordingProvider(delegate);
    }
  }

  static final class RecordingProvider implements AiProviderClient {
    private final AiProviderClient delegate;
    private final List<AiCompletionRequest> requests = new CopyOnWriteArrayList<>();
    private final List<AiCompletion> completions = new CopyOnWriteArrayList<>();

    RecordingProvider(AiProviderClient delegate) {
      this.delegate = delegate;
    }

    void reset() {
      requests.clear();
      completions.clear();
    }

    int calls() {
      return requests.size();
    }

    int toolCalls() {
      return completions.stream().mapToInt(completion -> completion.toolCalls().size()).sum();
    }

    @Override
    public AiCompletion complete(AiCompletionRequest request, Duration timeout) {
      requests.add(request);
      AiCompletion completion = delegate.complete(request, timeout);
      completions.add(completion);
      return completion;
    }
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
  }

  @LocalServerPort private int port;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcClient jdbc;
  @Autowired AppUserRepository users;
  @Autowired ProjectRepository projects;
  @Autowired SnapshotRepository snapshots;
  @Autowired AnalysisRunRepository runs;
  @Autowired AnalysisPipelineService pipeline;
  @Autowired ArtifactStorage storage;
  @Autowired AiContextBuilder contextBuilder;
  @Autowired AiProperties aiProperties;
  @Autowired RecordingProvider provider;
  @TempDir Path tempDir;

  @Test
  void evaluatesGoldSetAgainstRealProviderAndWritesMetadataOnlyReport() throws Exception {
    if (!aiProperties.isEnabled()) {
      throw new IllegalStateException(
          "Avaliação exige APP_AI_ENABLED=true e configuração app.ai.* válida no ambiente");
    }
    String goldSetPath = System.getenv("MIRANTE_AI_EVAL_GOLD_SET");
    Path goldSetFile =
        goldSetPath == null || goldSetPath.isBlank()
            ? Path.of(AiEvaluationSupport.DEFAULT_GOLD_SET_RESOURCE)
            : Path.of(goldSetPath.trim());
    AiEvaluationSupport.GoldSet goldSet = AiEvaluationSupport.loadGoldSet(goldSetFile);

    AiTestSupport.Seed seed =
        AiTestSupport.seedSucceededWithFixture(
            users,
            projects,
            snapshots,
            runs,
            pipeline,
            storage,
            jdbc,
            tempDir.resolve("seed"),
            RuleFactsDemo.SNAPSHOT);
    AiTestSupport.TestClient client =
        AiTestSupport.TestClient.login(port, seed.email(), objectMapper);
    String csrf = client.csrf();
    Map<String, String> evidencePaths = AiEvaluationSupport.evidencePaths(jdbc, seed.runId());
    List<AiEvaluationSupport.CaseResult> results = new ArrayList<>();

    for (AiEvaluationSupport.GoldCase goldCase : goldSet.cases()) {
      provider.reset();
      AiEvaluationSupport.UsageTotals usageBefore =
          AiEvaluationSupport.usageForRun(jdbc, seed.runId());
      long startNanos = System.nanoTime();
      String targetKey = null;
      List<String> failures = new ArrayList<>();
      int claimsCount = 0;
      int citationsCount = 0;
      int validCitations = 0;
      int invalidReturned = 0;
      int discardedInvalid = 0;
      int discardedClaims = 0;
      int claimsWithoutCitations = 0;
      int nonexistentEvidenceIds = 0;
      boolean expectedEvidenceHit = false;
      String status = "error";
      try {
        if (!goldCase.isQuestion()) {
          targetKey = AiEvaluationSupport.resolveTarget(jdbc, seed.runId(), goldCase.kind());
        }
        HttpResponse<String> response =
            goldCase.isQuestion()
                ? client.post(
                    "/api/runs/" + seed.runId() + "/questions",
                    Map.of("question", goldCase.question(), "consent", true),
                    csrf)
                : client.post(
                    "/api/runs/" + seed.runId() + "/explanations",
                    Map.of("kind", goldCase.kind(), "targetKey", targetKey, "consent", true),
                    csrf);
        if (response.statusCode() != 200) {
          failures.add("HTTP " + response.statusCode() + errorCode(response.body()));
        } else {
          Explanation explanation =
              objectMapper.readValue(response.body(), Explanation.class);
          status = explanation.status();
          Set<String> manifestEvidence =
              new HashSet<>(explanation.contextManifest().evidenceIds());
          Map<String, String> evidenceTexts =
              goldCase.isQuestion()
                  ? snapshotEvidenceTexts(
                      seed, explanation.contextManifest().evidenceIds())
                  : targetEvidenceTexts(seed.runId(), goldCase.kind(), targetKey);
          List<String> citedEvidenceIds = new ArrayList<>();
          for (Explanation.Claim claim : explanation.claims()) {
            claimsCount++;
            if (claim.citations().isEmpty()) claimsWithoutCitations++;
            for (Explanation.Citation citation : claim.citations()) {
              citationsCount++;
              citedEvidenceIds.add(citation.evidenceId());
              boolean exists =
                  manifestEvidence.contains(citation.evidenceId())
                      && evidencePaths.containsKey(citation.evidenceId());
              if (!exists) nonexistentEvidenceIds++;
              String evidenceText = evidenceTexts.get(citation.evidenceId());
              boolean valid =
                  exists
                      && evidenceText != null
                      && AiEvaluationSupport.isQuoteVerbatim(
                          citation.quote(), evidenceText);
              if (valid) validCitations++;
              else invalidReturned++;
            }
          }
          expectedEvidenceHit =
              AiEvaluationSupport.hitsExpectedEvidence(
                  citedEvidenceIds, evidencePaths, goldCase.expectedEvidencePaths());
          AiEvaluationSupport.GapCounts gaps =
              AiEvaluationSupport.parseGaps(explanation.gaps());
          discardedInvalid = gaps.invalidCitations();
          discardedClaims = gaps.droppedClaims();
          if (!goldCase.expectedStatus().equals(explanation.status())) {
            failures.add(
                "status esperado "
                    + goldCase.expectedStatus()
                    + ", obtido "
                    + explanation.status());
          }
          if (claimsWithoutCitations > 0) {
            failures.add("afirmações sem citação: " + claimsWithoutCitations);
          }
          if (invalidReturned > 0) {
            failures.add("citações retornadas inválidas: " + invalidReturned);
          }
          if (nonexistentEvidenceIds > 0) {
            failures.add("evidenceIds inexistentes: " + nonexistentEvidenceIds);
          }
        }
      } catch (Exception e) {
        failures.add("erro interno (" + e.getClass().getSimpleName() + ")");
      }
      long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
      AiEvaluationSupport.UsageTotals usage =
          AiEvaluationSupport.usageForRun(jdbc, seed.runId()).subtract(usageBefore);
      results.add(
          new AiEvaluationSupport.CaseResult(
              goldCase.id(),
              goldCase.kind(),
              status,
              goldCase.expectedStatus(),
              claimsCount,
              citationsCount,
              validCitations,
              invalidReturned,
              discardedInvalid,
              discardedClaims,
              claimsWithoutCitations,
              nonexistentEvidenceIds,
              provider.calls(),
              provider.toolCalls(),
              expectedEvidenceHit,
              usage.promptTokens(),
              usage.completionTokens(),
              usage.totalTokens(),
              usage.costMicros(),
              durationMs,
              failures));
    }

    AiEvaluationSupport.Report report =
        AiEvaluationSupport.aggregate(
            goldSet,
            aiProperties.getProviderName(),
            aiProperties.getModel(),
            results,
            List.of());
    Path reportPath = AiEvaluationSupport.reportPathFromEnvironment();
    AiEvaluationSupport.writeReport(reportPath, report, objectMapper);
    System.out.println(
        "AI_EVAL cases="
            + report.casesTotal()
            + " answered="
            + report.casesAnswered()
            + " citationsValid="
            + report.validCitations()
            + " discardedInvalid="
            + report.discardedInvalidCitations()
            + " claimsWithoutCitations="
            + report.claimsWithoutCitations()
            + " expectedHits="
            + report.expectedEvidenceHits()
            + " totalTokens="
            + report.totalTokens()
            + " costMicros="
            + report.costMicros()
            + " failures="
            + report.failures().size()
            + " report="
            + reportPath.toAbsolutePath());
    assertThat(report.casesTotal()).isEqualTo(goldSet.cases().size());
    assertThat(report.failures()).isEmpty();
  }

  private Map<String, String> targetEvidenceTexts(UUID runId, String kind, String targetKey) {
    AiContext context = contextBuilder.build(runId, kind, targetKey, null);
    Map<String, String> texts = new LinkedHashMap<>();
    for (AiContext.ContextEvidence evidence : context.evidence()) {
      texts.put(evidence.id(), AiEvaluationSupport.normalize(evidence.text()));
    }
    return texts;
  }

  private Map<String, String> snapshotEvidenceTexts(
      AiTestSupport.Seed seed, List<String> evidenceIds) throws Exception {
    Map<String, String> paths = AiEvaluationSupport.evidencePaths(jdbc, seed.runId());
    Path snapshotRoot =
        storage.root().resolve("snapshots").resolve(seed.snapshotId().toString()).normalize();
    Map<String, String> texts = new LinkedHashMap<>();
    for (String evidenceId : evidenceIds) {
      String relative = paths.get(evidenceId);
      if (relative == null) continue;
      Path file = snapshotRoot.resolve(relative).normalize();
      if (!file.startsWith(snapshotRoot) || !Files.isRegularFile(file)) continue;
      String raw = Files.readString(file, StandardCharsets.UTF_8);
      texts.put(
          evidenceId, AiEvaluationSupport.normalize(SecretRedactor.redact(raw).text()));
    }
    return texts;
  }

  private String errorCode(String body) {
    try {
      JsonNode root = objectMapper.readTree(body);
      String code = root.path("error").path("code").asString();
      return code == null || code.isBlank() ? "" : " (" + code + ")";
    } catch (Exception ignored) {
      return "";
    }
  }
}
