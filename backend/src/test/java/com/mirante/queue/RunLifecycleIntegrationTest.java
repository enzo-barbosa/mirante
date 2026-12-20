package com.mirante.queue;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.support.PostgresTestSupport;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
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
class RunLifecycleIntegrationTest {

  private static final Path FIXTURE =
      Path.of("..", "workers", "java", "src", "test", "resources", "fixtures", "spring-demo")
          .toAbsolutePath()
          .normalize();

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
    registry.add("app.worker.java-jar", () -> SlowWorkerJar.path().toString());
    registry.add("app.worker.timeout", () -> "30s");
    registry.add("app.worker.heartbeat-interval-ms", () -> "100");
  }

  @LocalServerPort private int port;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcClient jdbc;
  @Autowired ArtifactStorage storage;
  @Autowired SnapshotRepository snapshots;
  @Autowired AnalysisRunRepository runs;
  @Autowired RunQueueWorker queueWorker;
  @Autowired RunRecoveryService recoveryService;

  @BeforeEach
  void clearActiveRuns() {
    jdbc.sql("DELETE FROM analysis_run WHERE status IN ('queued', 'running')").update();
  }

  @Test
  void cancelQueuedRunIsImmediateIdempotentAndPreventsWorkerClaim() throws Exception {
    TestClient alice = new TestClient();
    login(alice, "cancel-queued-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Cancelar fila");
    Submissions submission = uploadZip(alice, csrf, projectId);
    assertThat(runs.findById(submission.runId()).orElseThrow().status).isEqualTo("queued");

    HttpResponseAndBody response = cancel(alice, csrf, submission.runId());
    assertThat(response.status()).isEqualTo(200);
    JsonNode cancelled = json(response);
    assertThat(cancelled.path("runId").asString()).isEqualTo(submission.runId().toString());
    assertThat(cancelled.path("status").asString()).isEqualTo("cancelled");
    assertThat(cancelled.path("stage").asString()).isEqualTo("cancelled");
    assertThat(cancelled.path("progress").asInt()).isZero();
    assertThat(cancelled.path("error").isNull()).isTrue();
    assertThat(cancelled.path("startedAt").isNull()).isTrue();
    assertThat(cancelled.path("finishedAt").asString()).isNotBlank();

    AnalysisRun run = runs.findById(submission.runId()).orElseThrow();
    assertThat(run.status).isEqualTo("cancelled");
    assertThat(run.stage).isEqualTo("cancelled");
    assertThat(run.cancelRequestedAt).isNotNull();
    assertThat(run.finishedAt).isNotNull();
    assertThat(run.errorCode).isNull();
    assertThat(run.errorMessage).isNull();

    assertThat(queueWorker.processNext()).isFalse();
    assertThat(runs.findById(submission.runId()).orElseThrow().status).isEqualTo("cancelled");

    HttpResponseAndBody repeat = cancel(alice, csrf, submission.runId());
    assertThat(repeat.status()).isEqualTo(200);
    assertThat(json(repeat).path("status").asString()).isEqualTo("cancelled");
  }

  @Test
  void cancelRunningRunSignalsWorkerKillsSubprocessAndFinishesCancelled() throws Exception {
    TestClient alice = new TestClient();
    login(alice, "cancel-running-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Cancelar execução");
    Submissions submission = uploadZip(alice, csrf, projectId);
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try {
      Future<Boolean> worker = executor.submit(() -> queueWorker.processNext());
      Path started = storage.workerTempDirectory(submission.runId()).resolve("started");
      awaitFile(started);

      AnalysisRun running = runs.findById(submission.runId()).orElseThrow();
      assertThat(running.status).isEqualTo("running");
      assertThat(running.stage).isEqualTo("parsing");
      assertThat(running.progress).isEqualTo(30);
      assertThat(running.heartbeatAt).isNotNull();

      HttpResponseAndBody cancelResponse = cancel(alice, csrf, submission.runId());
      assertThat(cancelResponse.status()).isEqualTo(202);
      assertThat(worker.get(10, TimeUnit.SECONDS)).isTrue();

      AnalysisRun cancelled = runs.findById(submission.runId()).orElseThrow();
      assertThat(cancelled.status).isEqualTo("cancelled");
      assertThat(cancelled.stage).isEqualTo("cancelled");
      assertThat(cancelled.progress).isEqualTo(30);
      assertThat(cancelled.errorCode).isNull();
      assertThat(cancelled.errorMessage).isNull();
      assertThat(cancelled.cancelRequestedAt).isNotNull();
      assertThat(cancelled.finishedAt).isNotNull();
      assertThat(storage.workerTempDirectory(submission.runId())).doesNotExist();
      assertThat(snapshots.findById(submission.snapshotId()).orElseThrow().status)
          .isEqualTo("ready");

      JsonNode status = json(alice.getStatus("/api/runs/" + submission.runId() + "/status"));
      assertThat(status.path("status").asString()).isEqualTo("cancelled");
      assertThat(status.path("stage").asString()).isEqualTo("cancelled");
      assertThat(status.path("error").isNull()).isTrue();
      assertError(
          alice.getStatus("/api/runs/" + submission.runId()), 409, "RUN_NOT_SUCCEEDED");
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  void cancelValidatesAuthCsrfOwnershipUuidAndTerminalStates() throws Exception {
    TestClient anonymous = new TestClient();
    HttpResponseAndBody anon =
        anonymous.postStatus("/api/runs/" + UUID.randomUUID() + "/cancel", null, null);
    assertThat(anon.status()).isEqualTo(401);
    assertThat(json(anon).path("error").path("code").asString()).isEqualTo("UNAUTHENTICATED");

    TestClient alice = new TestClient();
    login(alice, "cancel-check-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Validação cancelamento");
    Seed succeeded = seedRun(projectId, "ready", run -> run.status = "succeeded");
    Seed failed = seedRun(projectId, "ready", run -> run.status = "failed");
    Seed queued = seedRun(projectId, "ready", run -> {});

    assertError(cancelRaw(alice, queued.runId(), null), 403, "CSRF_INVALID");
    assertError(cancelRaw(alice, queued.runId(), "errado"), 403, "CSRF_INVALID");

    TestClient bob = new TestClient();
    login(bob, "cancel-check-bob-" + UUID.randomUUID() + "@example.com");
    String bobCsrf = csrf(bob);
    assertError(cancelRaw(bob, queued.runId(), bobCsrf), 404, "RUN_NOT_FOUND");
    assertError(cancelRaw(alice, UUID.randomUUID(), csrf), 404, "RUN_NOT_FOUND");
    assertError(cancelRaw(alice, succeeded.runId(), csrf), 409, "RUN_NOT_CANCELLABLE");
    assertError(cancelRaw(alice, failed.runId(), csrf), 409, "RUN_NOT_CANCELLABLE");
    assertError(
        alice.postStatus("/api/runs/not-a-uuid/cancel", null, csrf), 400, "INVALID_PARAMETER");

    HttpResponseAndBody queuedCancel = cancelRaw(alice, queued.runId(), csrf);
    assertThat(queuedCancel.status()).isEqualTo(200);
    assertThat(json(queuedCancel).path("status").asString()).isEqualTo("cancelled");
  }

  @Test
  void recoveryResolvesRunningRunsCleansPartialsAndKeepsReadySnapshots() throws Exception {
    TestClient alice = new TestClient();
    login(alice, "recovery-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Recuperação");

    Instant now = Instant.now();
    Seed interruptedPending =
        seedRun(
            projectId,
            "pending",
            run -> {
              run.status = "running";
              run.stage = "parsing";
              run.progress = 30;
              run.startedAt = now;
              run.heartbeatAt = now;
            });
    Path interruptedRunDir = storage.root().resolve("runs").resolve(interruptedPending.runId().toString());
    Files.createDirectories(interruptedRunDir.resolve("facts"));
    Files.writeString(interruptedRunDir.resolve("facts/partial.json"), "{}");
    Files.createDirectories(storage.workerTempDirectory(interruptedPending.runId()));
    Files.writeString(storage.workerTempDirectory(interruptedPending.runId()).resolve("facts.json"), "{}");
    Files.createDirectories(storage.ingestionStagingDirectory());
    Files.writeString(storage.zipStagingFile(interruptedPending.snapshotId()), "zip");
    Files.createDirectories(storage.extractionStagingDirectory(interruptedPending.snapshotId()));
    Files.createDirectories(storage.snapshotDirectory(interruptedPending.snapshotId()));
    Files.writeString(storage.snapshotDirectory(interruptedPending.snapshotId()).resolve("partial"), "x");

    Seed interruptedCancelled =
        seedRun(
            projectId,
            "ready",
            run -> {
              run.status = "running";
              run.stage = "publishing";
              run.progress = 90;
              run.startedAt = now;
              run.heartbeatAt = now;
              run.cancelRequestedAt = now;
            });
    Path cancelledRunDir = storage.root().resolve("runs").resolve(interruptedCancelled.runId().toString());
    Files.createDirectories(cancelledRunDir);
    Files.writeString(cancelledRunDir.resolve("partial.json"), "{}");
    Files.createDirectories(storage.workerTempDirectory(interruptedCancelled.runId()));
    Path readySnapshotDir = storage.snapshotDirectory(interruptedCancelled.snapshotId());
    Files.createDirectories(readySnapshotDir);
    Files.writeString(readySnapshotDir.resolve("pom.xml"), "<project/>");

    Seed succeeded =
        seedRun(projectId, "ready", run -> {
          run.status = "succeeded";
          run.stage = "published";
          run.progress = 100;
          run.finishedAt = now;
        });
    Path succeededRunDir = storage.root().resolve("runs").resolve(succeeded.runId().toString());
    Files.createDirectories(succeededRunDir.resolve("facts"));
    Files.writeString(succeededRunDir.resolve("facts/kept.json"), "{}");

    recoveryService.run(new DefaultApplicationArguments());
    assertThat(recoveryService.isReady()).isTrue();

    AnalysisRun interrupted = runs.findById(interruptedPending.runId()).orElseThrow();
    assertThat(interrupted.status).isEqualTo("failed");
    assertThat(interrupted.stage).isEqualTo("failed");
    assertThat(interrupted.errorCode).isEqualTo("ANALYSIS_INTERRUPTED");
    assertThat(interrupted.errorMessage).isNotBlank();
    assertThat(interrupted.finishedAt).isNotNull();
    assertThat(interruptedRunDir).doesNotExist();
    assertThat(storage.workerTempDirectory(interruptedPending.runId())).doesNotExist();
    assertThat(snapshots.findById(interruptedPending.snapshotId()).orElseThrow().status)
        .isEqualTo("failed");
    assertThat(storage.zipStagingFile(interruptedPending.snapshotId())).doesNotExist();
    assertThat(storage.extractionStagingDirectory(interruptedPending.snapshotId())).doesNotExist();
    assertThat(storage.snapshotDirectory(interruptedPending.snapshotId())).doesNotExist();

    AnalysisRun cancelled = runs.findById(interruptedCancelled.runId()).orElseThrow();
    assertThat(cancelled.status).isEqualTo("cancelled");
    assertThat(cancelled.stage).isEqualTo("cancelled");
    assertThat(cancelled.progress).isEqualTo(90);
    assertThat(cancelled.errorCode).isNull();
    assertThat(cancelled.finishedAt).isNotNull();
    assertThat(cancelledRunDir).doesNotExist();
    assertThat(storage.workerTempDirectory(interruptedCancelled.runId())).doesNotExist();
    assertThat(snapshots.findById(interruptedCancelled.snapshotId()).orElseThrow().status)
        .isEqualTo("ready");
    assertThat(readySnapshotDir.resolve("pom.xml")).exists();

    assertThat(runs.findById(succeeded.runId()).orElseThrow().status).isEqualTo("succeeded");
    assertThat(succeededRunDir.resolve("facts/kept.json")).exists();
    assertThat(recoveryService.recover()).isZero();
  }

  private void awaitFile(Path file) throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (!Files.exists(file) && System.nanoTime() < deadline) {
      Thread.sleep(20);
    }
    assertThat(file).exists();
  }

  private Submissions uploadZip(TestClient client, String csrf, UUID projectId)
      throws Exception {
    HttpResponseAndBody response =
        client.uploadZip(projectId, "fixture.zip", zipFixture(), csrf, true);
    assertThat(response.status()).isEqualTo(202);
    JsonNode body = json(response);
    return new Submissions(
        UUID.fromString(body.path("snapshotId").asString()),
        UUID.fromString(body.path("runId").asString()));
  }

  private Seed seedRun(UUID projectId, String snapshotStatus, Consumer<AnalysisRun> customizer) {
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
            snapshotStatus,
            "snapshots/" + snapshotId,
            now,
            now));
    AnalysisRun run = new AnalysisRun(runId, snapshotId, now);
    customizer.accept(run);
    runs.save(run);
    return new Seed(snapshotId, runId);
  }

  private void login(TestClient client, String email) throws Exception {
    HttpResponseAndBody response =
        client.postStatus(
            "/api/auth/local-login",
            Map.of("email", email, "displayName", "Lifecycle User"),
            null);
    assertThat(response.status()).isEqualTo(200);
  }

  private String csrf(TestClient client) throws Exception {
    HttpResponseAndBody me = client.getStatus("/api/auth/me");
    assertThat(me.status()).isEqualTo(200);
    String token = client.cookie("XSRF-TOKEN");
    assertThat(token).isNotBlank();
    return token;
  }

  private UUID createProject(TestClient client, String csrf, String name) throws Exception {
    HttpResponseAndBody response = client.postStatus("/api/projects", Map.of("name", name), csrf);
    assertThat(response.status()).isEqualTo(201);
    return UUID.fromString(json(response).path("id").asString());
  }

  private HttpResponseAndBody cancel(TestClient client, String csrf, UUID runId) throws Exception {
    return cancelRaw(client, runId, csrf);
  }

  private HttpResponseAndBody cancelRaw(TestClient client, UUID runId, String csrf)
      throws Exception {
    return client.postStatus("/api/runs/" + runId + "/cancel", null, csrf);
  }

  private JsonNode json(HttpResponseAndBody response) throws Exception {
    return objectMapper.readTree(response.body());
  }

  private void assertError(HttpResponseAndBody response, int status, String code)
      throws Exception {
    assertThat(response.status()).isEqualTo(status);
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
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ZipArchiveOutputStream out = new ZipArchiveOutputStream(bytes)) {
      out.setEncoding(StandardCharsets.UTF_8.name());
      List<Path> files;
      try (Stream<Path> paths = Files.walk(FIXTURE)) {
        files = paths.filter(Files::isRegularFile).sorted().toList();
      }
      for (Path file : files) {
        ZipArchiveEntry entry =
            new ZipArchiveEntry(FIXTURE.relativize(file).toString().replace('\\', '/'));
        entry.setUnixMode(0100644);
        out.putArchiveEntry(entry);
        out.write(Files.readAllBytes(file));
        out.closeArchiveEntry();
      }
    }
    return bytes.toByteArray();
  }

  private record Submissions(UUID snapshotId, UUID runId) {}

  private record Seed(UUID snapshotId, UUID runId) {}

  private record HttpResponseAndBody(int status, String body) {}

  /** Compila um jar fake mínimo que sinaliza início e dorme até ser morto pelo cancelamento. */
  private static final class SlowWorkerJar {
    private static Path path;

    static synchronized Path path() {
      if (path != null) return path;
      try {
        Path dir = Files.createTempDirectory("mirante-slow-worker-");
        Path source = dir.resolve("fake/SlowMain.java");
        Files.createDirectories(source.getParent());
        Files.writeString(
            source,
            """
            package fake;
            public class SlowMain {
              public static void main(String[] args) throws Exception {
                java.nio.file.Files.writeString(java.nio.file.Path.of("started"), "1");
                Thread.sleep(30_000L);
              }
            }
            """,
            StandardCharsets.UTF_8);
        Path classes = dir.resolve("classes");
        Files.createDirectories(classes);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertThat(compiler).isNotNull();
        int exit =
            compiler.run(
                null,
                null,
                null,
                "-d",
                classes.toString(),
                source.toString());
        assertThat(exit).isZero();
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, "fake.SlowMain");
        Path jar = dir.resolve("slow-worker.jar");
        List<Path> classFiles;
        try (Stream<Path> paths = Files.walk(classes)) {
          classFiles = paths.filter(Files::isRegularFile).sorted().toList();
        }
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), manifest)) {
          for (Path classFile : classFiles) {
            out.putNextEntry(
                new JarEntry(classes.relativize(classFile).toString().replace('\\', '/')));
            Files.copy(classFile, out);
            out.closeEntry();
          }
        }
        path = jar;
        jar.toFile().deleteOnExit();
        return jar;
      } catch (IOException e) {
        throw new IllegalStateException("não foi possível compilar o jar fake lento", e);
      }
    }
  }

  private final class TestClient {
    private final java.net.CookieManager cookies = new java.net.CookieManager();
    private final java.net.http.HttpClient http;

    private TestClient() {
      cookies.setCookiePolicy(java.net.CookiePolicy.ACCEPT_ALL);
      http = java.net.http.HttpClient.newBuilder().cookieHandler(cookies).build();
    }

    HttpResponseAndBody getStatus(String path) throws Exception {
      java.net.http.HttpResponse<String> response =
          http.send(
              java.net.http.HttpRequest.newBuilder(
                      java.net.URI.create("http://localhost:" + port + path))
                  .header("Accept", "application/json")
                  .GET()
                  .build(),
              java.net.http.HttpResponse.BodyHandlers.ofString());
      return new HttpResponseAndBody(response.statusCode(), response.body());
    }

    HttpResponseAndBody postStatus(String path, Object body, String csrf) throws Exception {
      String jsonBody = body == null ? null : objectMapper.writeValueAsString(body);
      java.net.http.HttpRequest.Builder builder =
          java.net.http.HttpRequest.newBuilder(
                  java.net.URI.create("http://localhost:" + port + path))
              .header("Accept", "application/json");
      if (csrf != null) builder.header("X-XSRF-TOKEN", csrf);
      if (jsonBody != null) {
        builder.header("Content-Type", "application/json");
        builder.POST(
            java.net.http.HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
      } else {
        builder.POST(java.net.http.HttpRequest.BodyPublishers.noBody());
      }
      java.net.http.HttpResponse<String> response =
          http.send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
      return new HttpResponseAndBody(response.statusCode(), response.body());
    }

    HttpResponseAndBody uploadZip(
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
      java.net.http.HttpRequest.Builder builder =
          java.net.http.HttpRequest.newBuilder(
                  java.net.URI.create(
                      "http://localhost:"
                          + port
                          + "/api/projects/"
                          + projectId
                          + "/snapshots/zip"))
              .header("Accept", "application/json")
              .header("Content-Type", "multipart/form-data; boundary=" + boundary)
              .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
      if (csrf != null) builder.header("X-XSRF-TOKEN", csrf);
      java.net.http.HttpResponse<String> response =
          http.send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
      return new HttpResponseAndBody(response.statusCode(), response.body());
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
