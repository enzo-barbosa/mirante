package com.mirante.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.analysis.AnalysisPipelineService;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.AppUserRepository;
import com.mirante.persistence.repository.ProjectRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.support.PostgresTestSupport;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AiKillSwitchIntegrationTest {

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
  @TempDir Path tempDir;

  @Test
  void disabledAiBlocksGenerationButStatusExplainsAvailability() throws Exception {
    AiTestSupport.Seed seed =
        AiTestSupport.seedSucceeded(
            users, projects, snapshots, runs, pipeline, storage, jdbc, tempDir);
    AiTestSupport.TestClient client =
        AiTestSupport.TestClient.login(port, seed.email(), objectMapper);
    String csrf = client.csrf();
    String moduleKey =
        jdbc.sql(
                "SELECT node_key FROM node WHERE run_id = :runId AND kind = 'module' ORDER BY node_key LIMIT 1")
            .param("runId", seed.runId())
            .query(String.class)
            .single();

    HttpResponse<String> disabled =
        client.post(
            "/api/runs/" + seed.runId() + "/explanations",
            Map.of("kind", "module", "targetKey", moduleKey, "consent", true),
            csrf);
    assertError(disabled, 503, "AI_DISABLED");

    // Kill switch é checado antes do consentimento.
    HttpResponse<String> withoutConsent =
        client.post(
            "/api/runs/" + seed.runId() + "/explanations",
            Map.of("kind", "module", "targetKey", moduleKey),
            csrf);
    assertError(withoutConsent, 503, "AI_DISABLED");

    HttpResponse<String> disabledQuestion =
        client.post(
            "/api/runs/" + seed.runId() + "/questions",
            Map.of("question", "Pergunta?", "consent", true),
            csrf);
    assertError(disabledQuestion, 503, "AI_DISABLED");

    HttpResponse<String> status = client.get("/api/runs/" + seed.runId() + "/ai/status");
    assertThat(status.statusCode()).isEqualTo(200);
    JsonNode json = objectMapper.readTree(status.body());
    assertThat(json.path("enabled").asBoolean()).isFalse();
    assertThat(json.path("providerName").asString()).isEqualTo("openai-compatible");
    assertThat(json.path("consentRequired").asBoolean()).isTrue();
    assertThat(json.path("dailyRequestsUsed").asLong()).isZero();
    assertThat(json.path("dailyRequestsLimit").asInt()).isEqualTo(20);
    assertThat(json.path("dailyTokensUsed").asLong()).isZero();
    assertThat(json.path("dailyTokensLimit").asInt()).isEqualTo(200_000);
    assertThat(json.path("globalBudgetExhausted").asBoolean()).isFalse();
    assertThat(status.body()).doesNotContain("api-key");
    assertThat(
            jdbc.sql("SELECT count(*) FROM ai_usage WHERE user_id = :userId")
                .param("userId", seed.userId())
                .query(Long.class)
                .single())
        .isZero();
    assertThat(
            jdbc.sql("SELECT count(*) FROM ai_explanation WHERE run_id = :runId")
                .param("runId", seed.runId())
                .query(Long.class)
                .single())
        .isZero();
  }

  private void assertError(HttpResponse<String> response, int status, String code)
      throws Exception {
    assertThat(response.statusCode()).isEqualTo(status);
    JsonNode body = objectMapper.readTree(response.body());
    assertThat(body.path("error").path("code").asString()).isEqualTo(code);
    assertThat(response.body()).doesNotContain("Exception").doesNotContain("at com.");
  }
}
