package com.mirante.queue;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.ingestion.GitHubResponse;
import com.mirante.ingestion.GitHubTransport;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.entity.AnalysisArtifact;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.AnalysisArtifactRepository;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.support.PostgresTestSupport;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"app.worker.timeout=30s"})
@ActiveProfiles("test")
@Import(RunQueueIntegrationTest.FakeTransportConfig.class)
class RunQueueIntegrationTest {

  private static final Path WORKER_JAR =
      Path.of("..", "workers", "java", "target", "mirante-java-worker.jar")
          .toAbsolutePath()
          .normalize();
  private static final Path FIXTURE =
      Path.of("..", "workers", "java", "src", "test", "resources", "fixtures", "spring-demo")
          .toAbsolutePath()
          .normalize();
  private static final Path TS_CLI =
      Path.of("..", "workers", "ts", "dist", "cli.js").toAbsolutePath().normalize();
  private static final String COMMIT_SHA = "0123456789abcdef0123456789abcdef01234567";

  @TestConfiguration
  static class FakeTransportConfig {
    @Bean
    @Primary
    FakeGitHubTransport fakeGitHubTransport() {
      return new FakeGitHubTransport();
    }
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
    registry.add("app.worker.java-jar", WORKER_JAR::toString);
    registry.add("app.worker.ts-cli", TS_CLI::toString);
  }

  @LocalServerPort private int port;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcClient jdbc;
  @Autowired ArtifactStorage storage;
  @Autowired SnapshotRepository snapshots;
  @Autowired AnalysisRunRepository runs;
  @Autowired AnalysisArtifactRepository artifacts;
  @Autowired RunQueueWorker queueWorker;
  @Autowired FakeGitHubTransport transport;

  @BeforeEach
  void cleanQueue() {
    jdbc.sql("DELETE FROM analysis_run WHERE status IN ('queued', 'running')").update();
    transport.reset();
  }

  @Test
  void emptyQueueReturnsFalse() {
    assertThat(queueWorker.processNext()).isFalse();
  }

  @Test
  void zipUploadFromApiRunsThroughRealWorkerAndPublishesModel() throws Exception {
    assertThat(WORKER_JAR).isRegularFile();
    assertThat(FIXTURE).isDirectory();
    TestClient alice = new TestClient();
    login(alice, "queue-zip-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Fila ZIP");

    HttpResponse<String> upload =
        alice.uploadZip(projectId, "spring-demo.zip", zipFixture(), csrf, true);
    assertThat(upload.statusCode()).isEqualTo(202);
    JsonNode submission = json(upload);
    assertThat(submission.path("status").asString()).isEqualTo("queued");
    UUID snapshotId = UUID.fromString(submission.path("snapshotId").asString());
    UUID runId = UUID.fromString(submission.path("runId").asString());

    AnalysisRun queued = runs.findById(runId).orElseThrow();
    assertThat(queued.status).isEqualTo("queued");
    assertThat(queued.stage).isEqualTo("queued");
    assertThat(queued.progress).isZero();

    JsonNode queuedStatus = json(alice.get("/api/runs/" + runId + "/status"));
    assertThat(queuedStatus.path("runId").asString()).isEqualTo(runId.toString());
    assertThat(queuedStatus.path("status").asString()).isEqualTo("queued");
    assertThat(queuedStatus.path("stage").asString()).isEqualTo("queued");
    assertThat(queuedStatus.path("progress").asInt()).isZero();
    assertThat(queuedStatus.path("error").isNull()).isTrue();
    assertThat(queuedStatus.path("createdAt").asString()).isNotBlank();
    assertThat(queuedStatus.path("startedAt").isNull()).isTrue();
    assertThat(queuedStatus.path("finishedAt").isNull()).isTrue();
    assertThat(queuedStatus.path("updatedAt").asString()).isNotBlank();
    assertError(alice.get("/api/runs/" + runId), 409, "RUN_NOT_SUCCEEDED");

    assertThat(queueWorker.processNext()).isTrue();

    JsonNode succeededStatus = json(alice.get("/api/runs/" + runId + "/status"));
    assertThat(succeededStatus.path("status").asString()).isEqualTo("succeeded");
    assertThat(succeededStatus.path("stage").asString()).isEqualTo("published");
    assertThat(succeededStatus.path("progress").asInt()).isEqualTo(100);
    assertThat(succeededStatus.path("error").isNull()).isTrue();
    assertThat(succeededStatus.path("startedAt").asString()).isNotBlank();
    assertThat(succeededStatus.path("finishedAt").asString()).isNotBlank();

    Snapshot ready = snapshots.findById(snapshotId).orElseThrow();
    assertThat(ready.status).isEqualTo("ready");
    AnalysisRun run = runs.findById(runId).orElseThrow();
    assertThat(run.status).isEqualTo("succeeded");
    assertThat(run.stage).isEqualTo("published");
    assertThat(run.progress).isEqualTo(100);
    assertThat(run.errorCode).isNull();
    assertThat(run.errorMessage).isNull();
    assertThat(run.startedAt).isNotNull();
    assertThat(run.finishedAt).isNotNull();
    assertThat(run.versions)
        .containsEntry("modelVersion", "v0")
        .containsEntry("rulesetVersion", com.mirante.rules.RuleRegistry.rulesetVersion());
    assertThat(((Map<?, ?>) run.versions.get("adapters")).get("java-analyzer"))
        .isEqualTo("0.1.0");
    assertThat(run.summary).containsEntry("findings", 0);
    assertThat(((Number) run.summary.get("nodes")).intValue()).isPositive();
    assertThat(((Number) run.summary.get("edges")).intValue()).isPositive();

    List<AnalysisArtifact> storedArtifacts =
        artifacts.findByRunIdOrderByKindAscProducerIdAsc(runId);
    assertThat(storedArtifacts).hasSize(1);
    AnalysisArtifact artifact = storedArtifacts.get(0);
    assertThat(artifact.kind).isEqualTo("facts");
    assertThat(artifact.producerId).isEqualTo("java-analyzer");
    assertThat(artifact.producerVersion).isEqualTo("0.1.0");
    assertThat(artifact.relPath)
        .isEqualTo("runs/" + runId + "/facts/java-analyzer-0.1.0.json");
    byte[] artifactBytes = storage.readArtifact(artifact.relPath);
    JsonNode facts = objectMapper.readTree(new String(artifactBytes, StandardCharsets.UTF_8));
    assertThat(facts.path("factsVersion").asString()).isEqualTo("v0");
    assertThat(facts.path("workerId").asString()).isEqualTo("java-analyzer");
    assertThat(facts.path("nodes").size()).isEqualTo(60);
    assertThat(facts.path("edges").size()).isEqualTo(29);
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();

    HttpResponse<String> summaryResponse = alice.get("/api/runs/" + runId);
    assertThat(summaryResponse.statusCode()).isEqualTo(200);
    JsonNode summary = json(summaryResponse);
    assertThat(summary.path("status").asString()).isEqualTo("succeeded");
    assertThat(summary.path("stage").asString()).isEqualTo("published");
    assertThat(summary.path("progress").asInt()).isEqualTo(100);
    assertThat(summary.path("summary").path("nodes").asInt()).isEqualTo(60);
    assertThat(summary.path("summary").path("edges").asInt())
        .isGreaterThanOrEqualTo(facts.path("edges").size());
    assertThat(summary.path("versions").path("adapters").path("java-analyzer").asString())
        .isEqualTo("0.1.0");

    HttpResponse<String> overviewResponse = alice.get("/api/runs/" + runId + "/overview");
    assertThat(overviewResponse.statusCode()).isEqualTo(200);
    assertThat(json(overviewResponse).path("modules").size()).isPositive();
    HttpResponse<String> flowsResponse = alice.get("/api/runs/" + runId + "/flows");
    assertThat(flowsResponse.statusCode()).isEqualTo(200);
    assertThat(json(flowsResponse).path("total").asInt()).isPositive();

    TestClient bob = new TestClient();
    login(bob, "queue-bob-" + UUID.randomUUID() + "@example.com");
    assertError(bob.get("/api/runs/" + runId + "/status"), 404, "RUN_NOT_FOUND");
    assertError(
        new TestClient().get("/api/runs/" + runId + "/status"),
        401,
        "UNAUTHENTICATED");
    assertError(
        alice.get("/api/runs/" + UUID.randomUUID() + "/status"),
        404,
        "RUN_NOT_FOUND");
    assertThat(queueWorker.processNext()).isFalse();
  }

  @Test
  void zipUploadWithFrontendRunsRealTsWorkerAndPublishesCrossStackModel() throws Exception {
    assertThat(TS_CLI).isRegularFile();
    TestClient alice = new TestClient();
    login(alice, "queue-multi-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Multi-stack");

    byte[] zip = zipWithEntries(frontendEntries(true));
    HttpResponse<String> upload =
        alice.uploadZip(projectId, "multi-stack.zip", zip, csrf, true);
    assertThat(upload.statusCode()).isEqualTo(202);
    JsonNode submission = json(upload);
    UUID runId = UUID.fromString(submission.path("runId").asString());

    assertThat(queueWorker.processNext()).isTrue();

    AnalysisRun run = runs.findById(runId).orElseThrow();
    assertThat(run.status).isEqualTo("succeeded");
    assertThat(run.stage).isEqualTo("published");
    assertThat(run.versions)
        .containsEntry("correlationVersion", "2")
        .containsEntry("flowBuilderVersion", "2");
    Map<?, ?> adapters = (Map<?, ?>) run.versions.get("adapters");
    assertThat(adapters.get("java-analyzer")).isEqualTo("0.1.0");
    assertThat(adapters.get("ts-analyzer")).isEqualTo("0.1.0");
    List<AnalysisArtifact> storedArtifacts =
        artifacts.findByRunIdOrderByKindAscProducerIdAsc(runId);
    assertThat(storedArtifacts)
        .extracting(artifact -> artifact.producerId)
        .containsExactly("java-analyzer", "ts-analyzer");
    assertThat(storedArtifacts.get(1).relPath)
        .isEqualTo("runs/" + runId + "/facts/ts-analyzer-0.1.0.json");
    JsonNode tsFacts =
        objectMapper.readTree(
            new String(
                storage.readArtifact(storedArtifacts.get(1).relPath), StandardCharsets.UTF_8));
    assertThat(tsFacts.path("workerId").asString()).isEqualTo("ts-analyzer");
    assertThat(tsFacts.path("language").asString()).isEqualTo("typescript");
    assertThat(tsFacts.path("httpCalls").size()).isEqualTo(5);
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();

    JsonNode summary = json(alice.get("/api/runs/" + runId));
    assertThat(summary.path("summary").path("flows").asInt()).isEqualTo(8);
    JsonNode metrics = summary.path("coverage").path("metrics");
    assertThat(metrics.path("model.nodes").asInt()).isGreaterThan(60);
    assertThat(metrics.path("model.edges.renders").asInt()).isEqualTo(1);
    assertThat(metrics.path("model.edges.http_calls").asInt()).isEqualTo(7);
    assertThat(metrics.path("worker.typescript.http_calls").asInt()).isEqualTo(5);
    assertThat(metrics.path("correlation.http_calls").asInt()).isEqualTo(5);
    assertThat(metrics.path("correlation.http_calls_linked").asInt()).isEqualTo(2);
    assertThat(metrics.path("correlation.http_calls_ambiguous").asInt()).isEqualTo(1);
    assertThat(metrics.path("correlation.http_calls_unlinked").asInt()).isEqualTo(2);

    JsonNode overview = json(alice.get("/api/runs/" + runId + "/overview"));
    assertThat(overview.path("modules"))
        .anySatisfy(
            module ->
                assertThat(module.path("key").asString()).isEqualTo("module:frontend:demo-web"));
    assertThat(overview.path("byLayer").path("frontend.module").asInt()).isEqualTo(1);
    assertThat(overview.path("byLayer").path("frontend.ui").asInt()).isEqualTo(2);
    assertThat(overview.path("byLayer").path("frontend.hook").asInt()).isEqualTo(1);
    assertThat(overview.path("byKind").path("ui_component").asInt()).isEqualTo(2);

    JsonNode flows = json(alice.get("/api/runs/" + runId + "/flows"));
    assertThat(flows.path("total").asInt()).isEqualTo(8);
    JsonNode chatFlow = null;
    for (JsonNode item : flows.path("items")) {
      assertThat(item.path("scope").asString()).isIn("backend", "e2e");
      assertThat(item.path("builderVersion").asString()).isEqualTo("2");
      if ("e2e".equals(item.path("scope").asString())
          && "ui_component".equals(item.path("entryNode").path("kind").asString())) {
        chatFlow = item;
      }
    }
    assertThat(chatFlow).isNotNull();
    String chatFlowKey = chatFlow.path("key").asString();
    JsonNode detail =
        json(
            alice.get(
                "/api/runs/" + runId + "/flows/detail?key="
                    + java.net.URLEncoder.encode(chatFlowKey, StandardCharsets.UTF_8)));
    assertThat(detail.path("scope").asString()).isEqualTo("e2e");
    assertThat(detail.path("builderVersion").asString()).isEqualTo("2");
    assertThat(detail.path("entryNode").path("layer").asString()).isEqualTo("frontend.ui");
    JsonNode steps = detail.path("steps");
    assertThat(steps.get(0).path("nodeKey").asString()).contains("ChatPanel");
    assertThat(steps.get(0).path("viaEdge").isNull()).isTrue();
    boolean hasHttpCall = false;
    boolean hasUnresolvedLeaf = false;
    for (JsonNode step : steps) {
      JsonNode viaEdge = step.path("viaEdge");
      if (!viaEdge.isNull() && "http_calls".equals(viaEdge.path("kind").asString())) {
        hasHttpCall = true;
      }
      if ("unresolved".equals(step.path("node").path("kind").asString())) {
        hasUnresolvedLeaf = true;
      }
    }
    assertThat(hasHttpCall).isTrue();
    assertThat(hasUnresolvedLeaf).isTrue();
    assertThat(metrics.path("model.flows").asInt()).isEqualTo(8);
  }

  @Test
  void frontendWithoutTsconfigRunsTsWorkerAndRecordsDiagnostic() throws Exception {
    assertThat(TS_CLI).isRegularFile();
    TestClient alice = new TestClient();
    login(alice, "queue-multi-notsconfig-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Frontend sem tsconfig");
    byte[] zip = zipWithEntries(Map.of("frontend/README.md", "sem tsconfig\n"));

    HttpResponse<String> upload =
        alice.uploadZip(projectId, "frontend-notsconfig.zip", zip, csrf, true);
    assertThat(upload.statusCode()).isEqualTo(202);
    UUID runId = UUID.fromString(json(upload).path("runId").asString());

    assertThat(queueWorker.processNext()).isTrue();

    AnalysisRun run = runs.findById(runId).orElseThrow();
    assertThat(run.status).isEqualTo("succeeded");
    Map<?, ?> adapters = (Map<?, ?>) run.versions.get("adapters");
    assertThat(adapters.get("java-analyzer")).isEqualTo("0.1.0");
    assertThat(adapters.get("ts-analyzer")).isEqualTo("0.1.0");
    assertThat(artifacts.findByRunIdOrderByKindAscProducerIdAsc(runId)).hasSize(2);
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();
    Integer diagnosticCount =
        jdbc.sql(
                """
                SELECT count(*) FROM diagnostic
                WHERE run_id = :runId AND code = 'TSCONFIG_NOT_FOUND'
                  AND producer_id = 'ts-analyzer'
                """)
            .param("runId", runId)
            .query(Integer.class)
            .single();
    assertThat(diagnosticCount).isEqualTo(1);
    JsonNode summary = json(alice.get("/api/runs/" + runId));
    assertThat(summary.path("coverage").path("metrics").path("correlation.http_calls").asInt())
        .isZero();
  }

  @Test
  void githubSubmissionRunsThroughFakeTransportAndRealWorker() throws Exception {
    TestClient alice = new TestClient();
    login(alice, "queue-gh-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Fila GitHub");
    byte[] tarGz = tarGzFixture();
    transport.enqueueJson(200, "[{\"sha\":\"" + COMMIT_SHA + "\"}]");
    transport.enqueueBytes(200, tarGz);

    HttpResponse<String> response =
        alice.post(
            "/api/projects/" + projectId + "/snapshots/github",
            Map.of("url", "https://github.com/octo/Fixture"),
            csrf);
    assertThat(response.statusCode()).isEqualTo(202);
    JsonNode submission = json(response);
    UUID snapshotId = UUID.fromString(submission.path("snapshotId").asString());
    UUID runId = UUID.fromString(submission.path("runId").asString());
    assertThat(submissionsStatus(snapshotId)).isEqualTo("pending");
    assertThat(runs.findById(runId).orElseThrow().status).isEqualTo("queued");

    assertThat(queueWorker.processNext()).isTrue();

    assertThat(transport.requests).hasSize(2);
    Snapshot ready = snapshots.findById(snapshotId).orElseThrow();
    assertThat(ready.status).isEqualTo("ready");
    assertThat(ready.contentHash).isEqualTo(sha256(tarGz));
    assertThat(ready.sourceRef)
        .isEqualTo("https://github.com/octo/Fixture/commit/" + COMMIT_SHA);
    assertThat(ready.contentRef)
        .isEqualTo("https://codeload.github.com/octo/Fixture/tar.gz/" + COMMIT_SHA);
    AnalysisRun run = runs.findById(runId).orElseThrow();
    assertThat(run.status).isEqualTo("succeeded");
    assertThat(run.stage).isEqualTo("published");
    assertThat(run.progress).isEqualTo(100);
    assertThat(run.summary).containsEntry("findings", 0);
    assertThat(artifacts.findByRunIdOrderByKindAscProducerIdAsc(runId)).hasSize(1);
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();
    assertThat(alice.get("/api/runs/" + runId + "/status").statusCode()).isEqualTo(200);
    assertThat(json(alice.get("/api/runs/" + runId + "/status")).path("status").asString())
        .isEqualTo("succeeded");
    assertThat(queueWorker.processNext()).isFalse();
  }

  @Test
  void invalidZipUploadMarksRunFailedAndExposesStableErrorStatus() throws Exception {
    TestClient alice = new TestClient();
    login(alice, "queue-fail-zip-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Falha ZIP");
    HttpResponse<String> upload =
        alice.uploadZip(
            projectId,
            "corrupt.zip",
            "not-a-zip".getBytes(StandardCharsets.UTF_8),
            csrf,
            true);
    assertThat(upload.statusCode()).isEqualTo(202);
    JsonNode submission = json(upload);
    UUID snapshotId = UUID.fromString(submission.path("snapshotId").asString());
    UUID runId = UUID.fromString(submission.path("runId").asString());

    assertThat(queueWorker.processNext()).isTrue();

    AnalysisRun run = runs.findById(runId).orElseThrow();
    assertThat(run.status).isEqualTo("failed");
    assertThat(run.stage).isEqualTo("failed");
    assertThat(run.errorCode).isEqualTo("ZIP_INVALID");
    assertThat(run.errorMessage).isNotBlank();
    assertThat(run.finishedAt).isNotNull();
    assertThat(snapshots.findById(snapshotId).orElseThrow().status).isEqualTo("failed");
    assertNoModelRows(runId);
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();

    HttpResponse<String> statusResponse = alice.get("/api/runs/" + runId + "/status");
    assertThat(statusResponse.statusCode()).isEqualTo(200);
    JsonNode status = json(statusResponse);
    assertThat(status.path("status").asString()).isEqualTo("failed");
    assertThat(status.path("stage").asString()).isEqualTo("failed");
    assertThat(status.path("error").path("code").asString()).isEqualTo("ZIP_INVALID");
    assertThat(status.path("error").path("message").asString()).isNotBlank();
    assertThat(status.path("finishedAt").asString()).isNotBlank();
    assertThat(statusResponse.body())
        .doesNotContain("Exception")
        .doesNotContain("at com.")
        .doesNotContain(storage.root().toString());
    assertError(alice.get("/api/runs/" + runId), 409, "RUN_NOT_SUCCEEDED");
  }

  @Test
  void githubNotFoundMarksRunFailedWithStableStatus() throws Exception {
    TestClient alice = new TestClient();
    login(alice, "queue-fail-gh-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Falha GitHub");
    transport.enqueueJson(404, "{}");
    HttpResponse<String> submission =
        alice.post(
            "/api/projects/" + projectId + "/snapshots/github",
            Map.of("url", "https://github.com/octo/Missing"),
            csrf);
    assertThat(submission.statusCode()).isEqualTo(202);
    UUID snapshotId = UUID.fromString(json(submission).path("snapshotId").asString());
    UUID runId = UUID.fromString(json(submission).path("runId").asString());

    assertThat(queueWorker.processNext()).isTrue();

    AnalysisRun run = runs.findById(runId).orElseThrow();
    assertThat(run.status).isEqualTo("failed");
    assertThat(run.stage).isEqualTo("failed");
    assertThat(run.errorCode).isEqualTo("REPOSITORY_NOT_FOUND");
    assertThat(snapshots.findById(snapshotId).orElseThrow().status).isEqualTo("failed");
    assertThat(transport.requests).hasSize(1);
    assertNoModelRows(runId);
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();
    JsonNode status = json(alice.get("/api/runs/" + runId + "/status"));
    assertThat(status.path("error").path("code").asString()).isEqualTo("REPOSITORY_NOT_FOUND");
    assertError(alice.get("/api/runs/" + runId), 409, "RUN_NOT_SUCCEEDED");
  }

  @Test
  void readySnapshotWithoutWorkspaceFailsAsWorkerFailedWithoutModel() throws Exception {
    TestClient alice = new TestClient();
    login(alice, "queue-worker-fail-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Falha worker");
    UUID runId = seedRun(projectId, run -> {});

    assertThat(queueWorker.processNext()).isTrue();

    AnalysisRun run = runs.findById(runId).orElseThrow();
    assertThat(run.status).isEqualTo("failed");
    assertThat(run.stage).isEqualTo("failed");
    assertThat(run.errorCode).isEqualTo("WORKER_FAILED");
    assertThat(run.finishedAt).isNotNull();
    assertNoModelRows(runId);
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();
    JsonNode status = json(alice.get("/api/runs/" + runId + "/status"));
    assertThat(status.path("error").path("code").asString()).isEqualTo("WORKER_FAILED");
  }

  @Test
  void statusEndpointExposesAllStatesToOwnerOnly() throws Exception {
    TestClient alice = new TestClient();
    login(alice, "queue-status-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Status");
    TestClient bob = new TestClient();
    login(bob, "queue-status-bob-" + UUID.randomUUID() + "@example.com");

    UUID queuedRunId = seedRun(projectId, run -> {});
    UUID runningRunId =
        seedRun(
            projectId,
            run -> {
              Instant now = Instant.now();
              run.status = "running";
              run.stage = "parsing";
              run.progress = 30;
              run.startedAt = now;
              run.updatedAt = now;
            });
    UUID failedRunId =
        seedRun(
            projectId,
            run -> {
              Instant now = Instant.now();
              run.status = "failed";
              run.stage = "failed";
              run.progress = 10;
              run.errorCode = "ZIP_INVALID";
              run.errorMessage = "ZIP inválido ou ausente";
              run.startedAt = now;
              run.finishedAt = now;
              run.updatedAt = now;
            });

    JsonNode queued = json(alice.get("/api/runs/" + queuedRunId + "/status"));
    assertThat(queued.path("status").asString()).isEqualTo("queued");
    assertThat(queued.path("stage").asString()).isEqualTo("queued");
    assertThat(queued.path("progress").asInt()).isZero();
    assertThat(queued.path("error").isNull()).isTrue();
    assertThat(queued.path("startedAt").isNull()).isTrue();
    assertThat(queued.path("finishedAt").isNull()).isTrue();

    JsonNode running = json(alice.get("/api/runs/" + runningRunId + "/status"));
    assertThat(running.path("status").asString()).isEqualTo("running");
    assertThat(running.path("stage").asString()).isEqualTo("parsing");
    assertThat(running.path("progress").asInt()).isEqualTo(30);
    assertThat(running.path("error").isNull()).isTrue();
    assertThat(running.path("startedAt").asString()).isNotBlank();
    assertThat(running.path("finishedAt").isNull()).isTrue();

    HttpResponse<String> failedResponse = alice.get("/api/runs/" + failedRunId + "/status");
    assertThat(failedResponse.statusCode()).isEqualTo(200);
    JsonNode failed = json(failedResponse);
    assertThat(failed.path("status").asString()).isEqualTo("failed");
    assertThat(failed.path("stage").asString()).isEqualTo("failed");
    assertThat(failed.path("progress").asInt()).isEqualTo(10);
    assertThat(failed.path("error").path("code").asString()).isEqualTo("ZIP_INVALID");
    assertThat(failed.path("error").path("message").asString()).isEqualTo("ZIP inválido ou ausente");
    assertThat(failed.path("startedAt").asString()).isNotBlank();
    assertThat(failed.path("finishedAt").asString()).isNotBlank();

    assertError(alice.get("/api/runs/" + queuedRunId), 409, "RUN_NOT_SUCCEEDED");
    assertError(alice.get("/api/runs/" + runningRunId), 409, "RUN_NOT_SUCCEEDED");
    assertError(alice.get("/api/runs/" + failedRunId), 409, "RUN_NOT_SUCCEEDED");

    TestClient anonymous = new TestClient();
    for (UUID runId : List.of(queuedRunId, runningRunId, failedRunId)) {
      assertError(anonymous.get("/api/runs/" + runId + "/status"), 401, "UNAUTHENTICATED");
      assertError(bob.get("/api/runs/" + runId + "/status"), 404, "RUN_NOT_FOUND");
    }
    assertError(
        alice.get("/api/runs/" + UUID.randomUUID() + "/status"), 404, "RUN_NOT_FOUND");
    assertError(alice.get("/api/runs/not-a-uuid/status"), 400, "INVALID_PARAMETER");

    jdbc.sql("UPDATE analysis_run SET status = 'failed', stage = 'failed' WHERE id = :id")
        .param("id", queuedRunId)
        .update();
    jdbc.sql("UPDATE analysis_run SET status = 'failed', stage = 'failed' WHERE id = :id")
        .param("id", runningRunId)
        .update();
  }

  private UUID seedRun(UUID projectId, Consumer<AnalysisRun> customizer) {
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Instant now = Instant.now();
    snapshots.save(
        new Snapshot(
            snapshotId,
            projectId,
            "zip",
            "fixture",
            "content-" + snapshotId,
            "hash-" + snapshotId,
            "ready",
            "snapshots/" + snapshotId,
            now,
            now));
    AnalysisRun run = new AnalysisRun(runId, snapshotId, now);
    customizer.accept(run);
    runs.save(run);
    return runId;
  }

  private String submissionsStatus(UUID snapshotId) {
    return snapshots.findById(snapshotId).orElseThrow().status;
  }

  private void assertNoModelRows(UUID runId) {
    for (String table :
        List.of("node", "edge", "flow", "evidence", "diagnostic", "coverage", "analysis_artifact")) {
      Long count =
          jdbc.sql("SELECT count(*) FROM " + table + " WHERE run_id = :runId")
              .param("runId", runId)
              .query(Long.class)
              .single();
      assertThat(count).as("linhas em %s", table).isZero();
    }
  }

  private void login(TestClient client, String email) throws Exception {
    HttpResponse<String> response =
        client.post(
            "/api/auth/local-login",
            Map.of("email", email, "displayName", "Queue User"),
            null);
    assertThat(response.statusCode()).isEqualTo(200);
  }

  private String csrf(TestClient client) throws Exception {
    HttpResponse<String> me = client.get("/api/auth/me");
    assertThat(me.statusCode()).isEqualTo(200);
    String token = client.cookie("XSRF-TOKEN");
    assertThat(token).isNotBlank();
    return token;
  }

  private UUID createProject(TestClient client, String csrf, String name) throws Exception {
    HttpResponse<String> response = client.post("/api/projects", Map.of("name", name), csrf);
    assertThat(response.statusCode()).isEqualTo(201);
    return UUID.fromString(json(response).path("id").asString());
  }

  private JsonNode json(HttpResponse<String> response) throws Exception {
    return objectMapper.readTree(response.body());
  }

  private void assertError(HttpResponse<String> response, int status, String code)
      throws Exception {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type").orElse(""))
        .startsWith("application/json");
    JsonNode body = json(response);
    assertThat(body.size()).isEqualTo(1);
    JsonNode error = body.path("error");
    assertThat(error.size()).isEqualTo(2);
    assertThat(error.path("code").asString()).isEqualTo(code);
    assertThat(error.path("message").asString()).isNotBlank();
    assertThat(response.body())
        .doesNotContain("Exception")
        .doesNotContain("SELECT ")
        .doesNotContain("stack_trace")
        .doesNotContain("at com.")
        .doesNotContain(storage.root().toString());
  }

  private byte[] zipFixture() throws IOException {
    return zipWithEntries(Map.of());
  }

  private byte[] zipWithEntries(Map<String, String> extraEntries) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ZipArchiveOutputStream out = new ZipArchiveOutputStream(bytes)) {
      out.setEncoding(StandardCharsets.UTF_8.name());
      for (Path file : fixtureFiles()) {
        writeZipEntry(out, FIXTURE.relativize(file).toString(), Files.readAllBytes(file));
      }
      for (Map.Entry<String, String> extra : extraEntries.entrySet()) {
        writeZipEntry(out, extra.getKey(), extra.getValue().getBytes(StandardCharsets.UTF_8));
      }
    }
    return bytes.toByteArray();
  }

  private static void writeZipEntry(ZipArchiveOutputStream out, String name, byte[] data)
      throws IOException {
    ZipArchiveEntry entry = new ZipArchiveEntry(name.replace('\\', '/'));
    entry.setUnixMode(0100644);
    out.putArchiveEntry(entry);
    out.write(data);
    out.closeArchiveEntry();
  }

  private static Map<String, String> frontendEntries(boolean withTsconfig) {
    Map<String, String> files = new java.util.LinkedHashMap<>();
    if (withTsconfig) {
      files.put(
          "frontend/tsconfig.json",
          """
          {
            "compilerOptions": {
              "target": "ES2022",
              "module": "ESNext",
              "moduleResolution": "Bundler",
              "jsx": "react-jsx",
              "strict": true
            },
            "include": ["src"]
          }
          """);
    }
    files.put("frontend/package.json", "{\"name\":\"demo-web\"}\n");
    files.put(
        "frontend/src/lib/api.ts",
        "import axios from 'axios'\nexport const api = axios.create({ baseURL: '' })\n");
    files.put(
        "frontend/src/components/Button.tsx",
        "export function Button() { return <button type=\"button\">ok</button> }\n");
    files.put(
        "frontend/src/components/ChatPanel.tsx",
        """
        import { api } from '../lib/api'
        import { Button } from './Button'

        export function ChatPanel({ id, method, path }: { id: string; method: string; path: string }) {
          const load = () => api.get(`/api/chats/${id}`)
          const change = () => fetch('/api/chats/status', { method })
          const missing = () => fetch('/api/missing')
          const dynamic = () => fetch(path)
          return (
            <section>
              <Button />
              <button type="button" onClick={() => void load()}>Abrir</button>
              <button type="button" onClick={() => void change()}>Alterar</button>
              <button type="button" onClick={() => void missing()}>Faltar</button>
              <button type="button" onClick={() => void dynamic()}>Dinâmico</button>
            </section>
          )
        }
        """);
    files.put(
        "frontend/src/hooks/useChat.ts",
        """
        import { api } from '../lib/api'

        export function useChat() {
          const send = (text: string) => api.post('/api/chats/messages', { text })
          return { send }
        }
        """);
    return files;
  }

  private byte[] tarGzFixture() throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (OutputStream output = bytes;
        GzipCompressorOutputStream gzip = new GzipCompressorOutputStream(output);
        TarArchiveOutputStream tar = new TarArchiveOutputStream(gzip)) {
      tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
      TarArchiveEntry root = new TarArchiveEntry("repo-sha/", true);
      root.setMode(0040755);
      tar.putArchiveEntry(root);
      tar.closeArchiveEntry();
      for (Path file : fixtureFiles()) {
        String name = "repo-sha/" + FIXTURE.relativize(file).toString().replace('\\', '/');
        byte[] data = Files.readAllBytes(file);
        TarArchiveEntry entry = new TarArchiveEntry(name);
        entry.setMode(0100644);
        entry.setSize(data.length);
        tar.putArchiveEntry(entry);
        tar.write(data);
        tar.closeArchiveEntry();
      }
    }
    return bytes.toByteArray();
  }

  private static List<Path> fixtureFiles() throws IOException {
    try (Stream<Path> paths = Files.walk(FIXTURE)) {
      return paths.filter(Files::isRegularFile).sorted().toList();
    }
  }

  private static String sha256(byte[] bytes) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  private static final class FakeGitHubTransport implements GitHubTransport {
    private final Deque<Object> queue = new ArrayDeque<>();
    private final List<URI> requests = new java.util.ArrayList<>();

    void reset() {
      queue.clear();
      requests.clear();
    }

    void enqueueJson(int status, String body) {
      queue.add(
          new GitHubResponse(
              status,
              Map.of("Content-Type", List.of("application/json")),
              new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8))));
    }

    void enqueueBytes(int status, byte[] body) {
      queue.add(
          new GitHubResponse(
              status,
              Map.of("Content-Type", List.of("application/octet-stream")),
              new ByteArrayInputStream(body)));
    }

    @Override
    public GitHubResponse get(URI uri, Map<String, String> headers) throws IOException {
      requests.add(uri);
      if (queue.isEmpty()) throw new IOException("sem resposta fake");
      Object next = queue.removeFirst();
      if (next instanceof IOException failure) throw failure;
      return (GitHubResponse) next;
    }
  }

  private final class TestClient {
    private final CookieManager cookies = new CookieManager();
    private final HttpClient http;

    private TestClient() {
      cookies.setCookiePolicy(CookiePolicy.ACCEPT_ALL);
      http = HttpClient.newBuilder().cookieHandler(cookies).build();
    }

    HttpResponse<String> get(String path) throws Exception {
      return http.send(
          HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
              .header("Accept", "application/json")
              .GET()
              .build(),
          HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> post(String path, Object body, String csrf) throws Exception {
      String jsonBody = body == null ? null : objectMapper.writeValueAsString(body);
      HttpRequest.Builder builder =
          HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
              .header("Accept", "application/json");
      if (csrf != null) builder.header("X-XSRF-TOKEN", csrf);
      if (jsonBody != null) {
        builder.header("Content-Type", "application/json");
        builder.POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
      } else {
        builder.POST(HttpRequest.BodyPublishers.noBody());
      }
      return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> uploadZip(
        UUID projectId, String filename, byte[] zip, String csrf, boolean includeFile)
        throws Exception {
      String boundary = "----mirante" + UUID.randomUUID().toString().replace("-", "");
      ByteArrayOutputStream body = new ByteArrayOutputStream();
      if (includeFile) {
        String header =
            "--"
                + boundary
                + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                + (filename == null ? "upload.zip" : filename)
                + "\"\r\nContent-Type: application/zip\r\n\r\n";
        body.write(header.getBytes(StandardCharsets.UTF_8));
        if (zip != null) body.write(zip);
        body.write("\r\n".getBytes(StandardCharsets.UTF_8));
      }
      body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
      HttpRequest.Builder builder =
          HttpRequest.newBuilder(
                  URI.create(
                      "http://localhost:"
                          + port
                          + "/api/projects/"
                          + projectId
                          + "/snapshots/zip"))
              .header("Accept", "application/json")
              .header("Content-Type", "multipart/form-data; boundary=" + boundary)
              .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
      if (csrf != null) builder.header("X-XSRF-TOKEN", csrf);
      return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    String cookie(String name) {
      return cookies.getCookieStore().getCookies().stream()
          .filter(cookie -> cookie.getName().equals(name))
          .map(java.net.HttpCookie::getValue)
          .findFirst()
          .orElse(null);
    }
  }
}
