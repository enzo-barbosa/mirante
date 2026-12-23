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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "app.ai.enabled=true",
      "app.ai.base-url=http://127.0.0.1:1/v1",
      "app.ai.model=test-model",
      "app.ai.api-key=test-key",
      "app.ai.provider-name=test-provider",
      "app.ai.timeout=3s",
      "app.ai.context-token-budget=8000",
      "app.ai.max-output-tokens=1500",
      "app.ai.daily-requests-per-user=20",
      "app.ai.daily-tokens-per-user=200000",
      "app.ai.global-monthly-budget-usd=5",
      "app.ai.input-usd-per-million=2",
      "app.ai.output-usd-per-million=4"
    })
@ActiveProfiles("test")
@Import(AiIntegrationTest.FakeProviderConfig.class)
@ExtendWith(OutputCaptureExtension.class)
class AiIntegrationTest {

  private static final String API_KEY = "test-key";

  @TestConfiguration
  static class FakeProviderConfig {
    @Bean
    @Primary
    FakeProvider fakeProvider() {
      return new FakeProvider();
    }
  }

  static class FakeProvider implements AiProviderClient {
    private final ConcurrentLinkedQueue<Object> responses = new ConcurrentLinkedQueue<>();
    private final List<AiCompletionRequest> requests = new CopyOnWriteArrayList<>();

    void reset() {
      responses.clear();
      requests.clear();
    }

    void enqueue(AiCompletion completion) {
      responses.add(completion);
    }

    void enqueueFailure(RuntimeException failure) {
      responses.add(failure);
    }

    List<AiCompletionRequest> requests() {
      return List.copyOf(requests);
    }

    @Override
    public AiCompletion complete(AiCompletionRequest request, java.time.Duration timeout) {
      requests.add(request);
      Object next = responses.poll();
      if (next == null) throw new AiProviderException("Sem resposta fake");
      if (next instanceof RuntimeException runtime) throw runtime;
      return (AiCompletion) next;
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
  @Autowired FakeProvider fakeProvider;
  @TempDir Path tempDir;

  @BeforeEach
  void resetProvider() {
    fakeProvider.reset();
  }

  @Test
  void explainsModuleCachesResultAndRecordsUsage(CapturedOutput output) throws Exception {
    AiTestSupport.Seed seed = seedSucceeded();
    AiTestSupport.TestClient client =
        AiTestSupport.TestClient.login(port, seed.email(), objectMapper);
    String csrf = client.csrf();
    String moduleKey = first("SELECT node_key FROM node WHERE run_id = :runId AND kind = 'module' ORDER BY node_key LIMIT 1", seed.runId());

    AiContext context = contextBuilder.build(seed.runId(), "module", moduleKey, null);
    AiContext.ContextEvidence evidence = context.evidence().get(0);
    String quote = evidence.lines().get(0).text();
    fakeProvider.enqueue(
        new AiProviderClient.AiCompletion(
            responseJson("A classe principal foi localizada.", evidence.id(), quote), 120, 30, 150));

    HttpResponse<String> response =
        client.post(
            "/api/runs/" + seed.runId() + "/explanations",
            Map.of("kind", "module", "targetKey", moduleKey, "consent", true),
            csrf);
    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode explanation = objectMapper.readTree(response.body());
    assertThat(explanation.path("schemaVersion").asString()).isEqualTo("v0");
    assertThat(explanation.path("kind").asString()).isEqualTo("module");
    assertThat(explanation.path("targetKey").asString()).isEqualTo(moduleKey);
    assertThat(explanation.path("status").asString()).isEqualTo("answered");
    assertThat(explanation.path("claims")).hasSize(1);
    assertThat(explanation.path("model").path("provider").asString()).isEqualTo("test-provider");
    assertThat(explanation.path("model").path("modelId").asString()).isEqualTo("test-model");
    assertThat(explanation.path("contextManifest").path("runId").asString())
        .isEqualTo(seed.runId().toString());
    assertThat(response.body()).doesNotContain(API_KEY);

    assertThat(fakeProvider.requests()).hasSize(1);
    AiProviderClient.AiCompletionRequest sent = fakeProvider.requests().get(0);
    assertThat(sent.model()).isEqualTo("test-model");
    assertThat(sent.maxOutputTokens()).isEqualTo(1500);
    assertThat(sent.messages()).hasSize(2);
    assertThat(sent.messages().get(0).role()).isEqualTo("system");
    assertThat(sent.messages().get(0).content()).contains("DADOS_DO_RUN_NAO_CONFIAVEIS");
    assertThat(sent.messages().get(1).role()).isEqualTo("user");
    assertThat(sent.messages().get(1).content()).contains("DADOS_DO_RUN_NAO_CONFIAVEIS");

    assertThat(count("SELECT count(*) FROM ai_explanation WHERE run_id = :runId", seed.runId())).isEqualTo(1);
    Map<String, Object> cache =
        jdbc.sql(
                "SELECT provider, model_id, prompt_version, context_version, status, input_tokens, output_tokens, cost_micros FROM ai_explanation WHERE run_id = :runId")
            .param("runId", seed.runId())
            .query((rs, rowNum) -> map(
                "provider", rs.getString("provider"),
                "model", rs.getString("model_id"),
                "prompt", rs.getString("prompt_version"),
                "context", rs.getString("context_version"),
                "status", rs.getString("status"),
                "input", rs.getInt("input_tokens"),
                "output", rs.getInt("output_tokens"),
                "cost", rs.getLong("cost_micros")))
            .single();
    assertThat(cache)
        .containsEntry("provider", "test-provider")
        .containsEntry("model", "test-model")
        .containsEntry("prompt", "v1")
        .containsEntry("context", "1")
        .containsEntry("status", "answered")
        .containsEntry("input", 120)
        .containsEntry("output", 30)
        .containsEntry("cost", 360L);

    Map<String, Object> usage =
        jdbc.sql(
                "SELECT user_id, run_id, request_kind, status, prompt_tokens, completion_tokens, total_tokens, cost_micros FROM ai_usage WHERE run_id = :runId")
            .param("runId", seed.runId())
            .query((rs, rowNum) -> map(
                "user", rs.getObject("user_id", UUID.class),
                "run", rs.getObject("run_id", UUID.class),
                "kind", rs.getString("request_kind"),
                "status", rs.getString("status"),
                "prompt", rs.getInt("prompt_tokens"),
                "completion", rs.getInt("completion_tokens"),
                "total", rs.getInt("total_tokens"),
                "cost", rs.getLong("cost_micros")))
            .single();
    assertThat(usage)
        .containsEntry("user", seed.userId())
        .containsEntry("run", seed.runId())
        .containsEntry("kind", "module")
        .containsEntry("status", "succeeded")
        .containsEntry("prompt", 120)
        .containsEntry("completion", 30)
        .containsEntry("total", 150)
        .containsEntry("cost", 360L);

    // Cache hit: não chama o provedor nem cria nova linha de uso.
    HttpResponse<String> cached =
        client.post(
            "/api/runs/" + seed.runId() + "/explanations",
            Map.of("kind", "module", "targetKey", moduleKey, "consent", true),
            csrf);
    assertThat(cached.statusCode()).isEqualTo(200);
    assertThat(objectMapper.readTree(cached.body())).isEqualTo(explanation);
    assertThat(fakeProvider.requests()).hasSize(1);
    assertThat(count("SELECT count(*) FROM ai_usage WHERE run_id = :runId", seed.runId())).isEqualTo(1);

    HttpResponse<String> status = client.get("/api/runs/" + seed.runId() + "/ai/status");
    assertThat(status.statusCode()).isEqualTo(200);
    JsonNode statusJson = objectMapper.readTree(status.body());
    assertThat(statusJson.path("enabled").asBoolean()).isTrue();
    assertThat(statusJson.path("providerName").asString()).isEqualTo("test-provider");
    assertThat(statusJson.path("consentRequired").asBoolean()).isTrue();
    assertThat(statusJson.path("dailyRequestsUsed").asLong()).isEqualTo(1);
    assertThat(statusJson.path("dailyRequestsLimit").asInt()).isEqualTo(20);
    assertThat(statusJson.path("dailyTokensUsed").asLong()).isEqualTo(150);
    assertThat(statusJson.path("dailyTokensLimit").asInt()).isEqualTo(200_000);
    assertThat(statusJson.path("globalBudgetExhausted").asBoolean()).isFalse();

    assertThat(output.getOut())
        .doesNotContain(API_KEY)
        .doesNotContain("A classe principal foi localizada.")
        .doesNotContain(quote);
  }

  @Test
  void validatesCitationFallbackCachesAndUsesActualOrReservedUsage() throws Exception {
    AiTestSupport.Seed seed = seedSucceeded();
    AiTestSupport.TestClient client =
        AiTestSupport.TestClient.login(port, seed.email(), objectMapper);
    String csrf = client.csrf();
    String findingKey = first("SELECT finding_key FROM finding WHERE run_id = :runId ORDER BY rule_id, finding_key LIMIT 1", seed.runId());

    fakeProvider.enqueue(
        new AiProviderClient.AiCompletion(
            responseJson("Sem base", "ev-inexistente", "trecho inventado"), 50, 10, 60));
    HttpResponse<String> response =
        client.post(
            "/api/runs/" + seed.runId() + "/explanations",
            Map.of("kind", "finding", "targetKey", findingKey, "consent", true),
            csrf);
    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode explanation = objectMapper.readTree(response.body());
    assertThat(explanation.path("status").asString()).isEqualTo("insufficient_evidence");
    assertThat(explanation.path("claims").isEmpty()).isTrue();
    assertThat(explanation.path("fallback").asString()).isEqualTo("não há evidência na análise");
    assertThat(explanation.path("gaps").toString()).contains("citação(ões) inválida(s)");

    // Fallback também é cacheado e não consome quota no hit.
    HttpResponse<String> cached =
        client.post(
            "/api/runs/" + seed.runId() + "/explanations",
            Map.of("kind", "finding", "targetKey", findingKey, "consent", true),
            csrf);
    assertThat(cached.statusCode()).isEqualTo(200);
    assertThat(objectMapper.readTree(cached.body()).path("status").asString())
        .isEqualTo("insufficient_evidence");
    assertThat(fakeProvider.requests()).hasSize(1);

    // Sem uso retornado pelo provedor, vale a reserva conservadora.
    String flowKey = first("SELECT flow_key FROM flow WHERE run_id = :runId ORDER BY flow_key LIMIT 1", seed.runId());
    fakeProvider.enqueue(new AiProviderClient.AiCompletion("{\"claims\":[]}", null, null, null));
    HttpResponse<String> second =
        client.post(
            "/api/runs/" + seed.runId() + "/explanations",
            Map.of("kind", "flow", "targetKey", flowKey, "consent", true),
            csrf);
    assertThat(second.statusCode()).isEqualTo(200);
    Map<String, Object> reservedUsage =
        jdbc.sql(
                "SELECT status, prompt_tokens, completion_tokens, total_tokens, cost_micros FROM ai_usage WHERE run_id = :runId AND request_kind = 'flow'")
            .param("runId", seed.runId())
            .query((rs, rowNum) -> map(
                "status", rs.getString("status"),
                "prompt", rs.getInt("prompt_tokens"),
                "completion", rs.getInt("completion_tokens"),
                "total", rs.getInt("total_tokens"),
                "cost", rs.getLong("cost_micros")))
            .single();
    assertThat(reservedUsage).containsEntry("status", "succeeded").containsEntry("completion", 1500);
    int reservedPrompt = (Integer) reservedUsage.get("prompt");
    assertThat(reservedPrompt).isPositive();
    assertThat(reservedUsage.get("total")).isEqualTo(1500 + reservedPrompt);
    assertThat(reservedUsage.get("cost"))
        .isEqualTo((long) reservedPrompt * 2 + 1500L * 4);
  }

  @Test
  void providerFailureReturns502WithoutCacheOrPartialExplanation() throws Exception {
    AiTestSupport.Seed seed = seedSucceeded();
    AiTestSupport.TestClient client =
        AiTestSupport.TestClient.login(port, seed.email(), objectMapper);
    String csrf = client.csrf();
    String flowKey = first("SELECT flow_key FROM flow WHERE run_id = :runId ORDER BY flow_key LIMIT 1", seed.runId());

    fakeProvider.enqueueFailure(new AiProviderException("falha simulada"));
    HttpResponse<String> failed =
        client.post(
            "/api/runs/" + seed.runId() + "/explanations",
            Map.of("kind", "flow", "targetKey", flowKey, "consent", true),
            csrf);
    assertError(failed, 502, "AI_PROVIDER_FAILED");
    assertThat(count("SELECT count(*) FROM ai_explanation WHERE run_id = :runId", seed.runId())).isZero();
    assertThat(count("SELECT count(*) FROM ai_usage WHERE run_id = :runId", seed.runId())).isEqualTo(1);
    Map<String, Object> failedUsage =
        jdbc.sql(
                "SELECT status, prompt_tokens, completion_tokens, total_tokens, cost_micros FROM ai_usage WHERE run_id = :runId")
            .param("runId", seed.runId())
            .query((rs, rowNum) -> map(
                "status", rs.getString("status"),
                "prompt", rs.getInt("prompt_tokens"),
                "completion", rs.getInt("completion_tokens"),
                "total", rs.getInt("total_tokens"),
                "cost", rs.getLong("cost_micros")))
            .single();
    assertThat(failedUsage)
        .containsEntry("status", "failed")
        .containsEntry("completion", 1500);
    assertThat(((Integer) failedUsage.get("total"))).isGreaterThan(1500);
    assertThat(((Long) failedUsage.get("cost"))).isGreaterThan(0L);

    fakeProvider.enqueue(new AiProviderClient.AiCompletion("not-json", 10, 5, 15));
    HttpResponse<String> malformed =
        client.post(
            "/api/runs/" + seed.runId() + "/explanations",
            Map.of("kind", "flow", "targetKey", flowKey, "consent", true),
            csrf);
    assertError(malformed, 502, "AI_PROVIDER_FAILED");
    assertThat(count("SELECT count(*) FROM ai_explanation WHERE run_id = :runId", seed.runId())).isZero();
    Map<String, Object> malformedUsage =
        jdbc.sql(
                "SELECT status, prompt_tokens, completion_tokens, total_tokens, cost_micros FROM ai_usage WHERE run_id = :runId ORDER BY created_at DESC, id DESC LIMIT 1")
            .param("runId", seed.runId())
            .query((rs, rowNum) -> map(
                "status", rs.getString("status"),
                "prompt", rs.getInt("prompt_tokens"),
                "completion", rs.getInt("completion_tokens"),
                "total", rs.getInt("total_tokens"),
                "cost", rs.getLong("cost_micros")))
            .single();
    assertThat(malformedUsage)
        .containsEntry("status", "failed")
        .containsEntry("prompt", 10)
        .containsEntry("completion", 5)
        .containsEntry("total", 15)
        .containsEntry("cost", 40L);

    fakeProvider.enqueue(
        new AiProviderClient.AiCompletion(
            "{\"claims\":[{\"text\":\"sem citações\",\"citations\":[]}],\"extra\":true}", 20, 8, 28));
    HttpResponse<String> invalidShape =
        client.post(
            "/api/runs/" + seed.runId() + "/explanations",
            Map.of("kind", "flow", "targetKey", flowKey, "consent", true),
            csrf);
    assertError(invalidShape, 502, "AI_PROVIDER_FAILED");
    assertThat(count("SELECT count(*) FROM ai_explanation WHERE run_id = :runId", seed.runId())).isZero();
    assertThat(count("SELECT count(*) FROM ai_usage WHERE run_id = :runId", seed.runId())).isEqualTo(3);
  }

  @Test
  void enforcesAuthCsrfOwnershipValidationConsentAndRunStatus() throws Exception {
    AiTestSupport.Seed owned = seedSucceeded();
    AiTestSupport.TestClient anonymous = new AiTestSupport.TestClient(port, objectMapper);
    HttpResponse<String> unauth =
        anonymous.post(
            "/api/runs/" + owned.runId() + "/explanations",
            Map.of("kind", "module", "targetKey", "module:x", "consent", true),
            null);
    assertError(unauth, 401, "UNAUTHENTICATED");
    assertError(anonymous.get("/api/runs/" + owned.runId() + "/ai/status"), 401, "UNAUTHENTICATED");

    AiTestSupport.TestClient client =
        AiTestSupport.TestClient.login(port, owned.email(), objectMapper);
    String csrf = client.csrf();
    assertError(
        client.post(
            "/api/runs/" + owned.runId() + "/explanations",
            Map.of("kind", "module", "targetKey", "module:x", "consent", true),
            null),
        403,
        "CSRF_INVALID");

    assertError(
        client.post("/api/runs/" + owned.runId() + "/explanations", null, csrf),
        400,
        "INVALID_PARAMETER");
    assertError(
        client.post(
            "/api/runs/" + owned.runId() + "/explanations",
            Map.of("kind", "question", "targetKey", "x", "consent", true),
            csrf),
        400,
        "INVALID_PARAMETER");
    assertError(
        client.post(
            "/api/runs/" + owned.runId() + "/explanations",
            Map.of("kind", "module", "targetKey", " ", "consent", true),
            csrf),
        400,
        "INVALID_PARAMETER");
    assertError(
        client.post("/api/runs/" + owned.runId() + "/explanations", "{\"kind\":", csrf),
        400,
        "INVALID_PARAMETER");
    assertError(
        client.post(
            "/api/runs/" + owned.runId() + "/explanations",
            Map.of("kind", "module", "targetKey", "module:x", "consent", false),
            csrf),
        400,
        "AI_CONSENT_REQUIRED");
    assertError(
        client.post(
            "/api/runs/" + owned.runId() + "/explanations",
            Map.of("kind", "module", "targetKey", "module:x", "consent", true),
            csrf),
        404,
        "MODULE_NOT_FOUND");

    AiTestSupport.Seed queued =
        AiTestSupport.seedQueued(users, projects, snapshots, runs);
    AiTestSupport.TestClient queuedClient =
        AiTestSupport.TestClient.login(port, queued.email(), objectMapper);
    assertError(
        queuedClient.post(
            "/api/runs/" + queued.runId() + "/explanations",
            Map.of("kind", "module", "targetKey", "module:x", "consent", true),
            queuedClient.csrf()),
        409,
        "RUN_NOT_SUCCEEDED");
    assertError(
        queuedClient.get("/api/runs/" + queued.runId() + "/ai/status"),
        409,
        "RUN_NOT_SUCCEEDED");

    AiTestSupport.Seed foreign = seedSucceeded();
    assertError(
        client.post(
            "/api/runs/" + foreign.runId() + "/explanations",
            Map.of("kind", "module", "targetKey", "module:x", "consent", true),
            csrf),
        404,
        "RUN_NOT_FOUND");
    assertError(
        client.get("/api/runs/" + foreign.runId() + "/ai/status"), 404, "RUN_NOT_FOUND");
    assertError(client.get("/api/runs/not-a-uuid/ai/status"), 400, "INVALID_PARAMETER");
    assertError(
        client.post(
            "/api/runs/" + UUID.randomUUID() + "/explanations",
            Map.of("kind", "module", "targetKey", "module:x", "consent", true),
            csrf),
        404,
        "RUN_NOT_FOUND");

    assertThat(fakeProvider.requests()).isEmpty();
    assertThat(count("SELECT count(*) FROM ai_usage WHERE run_id = :runId", owned.runId())).isZero();
    assertThat(count("SELECT count(*) FROM ai_usage WHERE run_id = :runId", queued.runId())).isZero();
  }

  @Test
  void deletingRunCascadesCacheAndKeepsUsageWithNullRunId() throws Exception {
    AiTestSupport.Seed seed = seedSucceeded();
    AiTestSupport.TestClient client =
        AiTestSupport.TestClient.login(port, seed.email(), objectMapper);
    String csrf = client.csrf();
    String moduleKey = first("SELECT node_key FROM node WHERE run_id = :runId AND kind = 'module' ORDER BY node_key LIMIT 1", seed.runId());
    AiContext context = contextBuilder.build(seed.runId(), "module", moduleKey, null);
    AiContext.ContextEvidence evidence = context.evidence().get(0);
    fakeProvider.enqueue(
        new AiProviderClient.AiCompletion(
            responseJson("Explicação.", evidence.id(), evidence.lines().get(0).text()), 100, 20, 120));
    HttpResponse<String> response =
        client.post(
            "/api/runs/" + seed.runId() + "/explanations",
            Map.of("kind", "module", "targetKey", moduleKey, "consent", true),
            csrf);
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(count("SELECT count(*) FROM ai_explanation WHERE run_id = :runId", seed.runId())).isEqualTo(1);
    assertThat(count("SELECT count(*) FROM ai_usage WHERE run_id = :runId", seed.runId())).isEqualTo(1);

    jdbc.sql("DELETE FROM analysis_run WHERE id = :runId")
        .param("runId", seed.runId())
        .update();
    assertThat(count("SELECT count(*) FROM ai_explanation WHERE run_id = :runId", seed.runId())).isZero();
    assertThat(count("SELECT count(*) FROM ai_usage WHERE user_id = :userId", seed.userId())).isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT count(*) FROM ai_usage WHERE user_id = :userId AND run_id IS NULL")
                .param("userId", seed.userId())
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  private static Map<String, Object> map(Object... pairs) {
    Map<String, Object> result = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      result.put((String) pairs[i], pairs[i + 1]);
    }
    return result;
  }

  private String responseJson(String text, String evidenceId, String quote) throws Exception {
    return objectMapper.writeValueAsString(
        Map.of(
            "claims",
            List.of(
                Map.of(
                    "text", text,
                    "citations",
                    List.of(Map.of("evidenceId", evidenceId, "quote", quote))))));
  }

  private AiTestSupport.Seed seedSucceeded() throws Exception {
    return AiTestSupport.seedSucceeded(
        users, projects, snapshots, runs, pipeline, storage, jdbc, tempDir);
  }

  private String first(String sql, UUID runId) {
    return jdbc.sql(sql).param("runId", runId).query(String.class).single();
  }

  private long count(String sql, UUID id) {
    Long result =
        jdbc.sql(sql)
            .param(sql.contains("user_id") ? "userId" : "runId", id)
            .query(Long.class)
            .single();
    return result == null ? 0 : result;
  }

  private void assertError(HttpResponse<String> response, int status, String code)
      throws Exception {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type").orElse(""))
        .startsWith("application/json");
    JsonNode body = objectMapper.readTree(response.body());
    assertThat(body.size()).isEqualTo(1);
    assertThat(body.path("error").path("code").asString()).isEqualTo(code);
    assertThat(body.path("error").path("message").asString()).isNotBlank();
    assertThat(response.body())
        .doesNotContain("Exception")
        .doesNotContain(API_KEY)
        .doesNotContain("stack_trace")
        .doesNotContain("at com.");
  }
}
