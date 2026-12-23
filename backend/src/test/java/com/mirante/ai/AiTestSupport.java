package com.mirante.ai;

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
import com.mirante.support.RuleFactsDemo;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

/** Apoio aos testes de integração da IA: seed real, snapshot em volume e cliente HTTP com CSRF. */
final class AiTestSupport {

  private AiTestSupport() {}

  record Seed(
      UUID userId, UUID projectId, UUID snapshotId, UUID runId, String email) {}

  static Seed seedQueued(
      AppUserRepository users,
      ProjectRepository projects,
      SnapshotRepository snapshots,
      AnalysisRunRepository runs)
      throws Exception {
    return seed(users, projects, snapshots, runs, null, null, null, null, false, null);
  }

  static Seed seedSucceeded(
      AppUserRepository users,
      ProjectRepository projects,
      SnapshotRepository snapshots,
      AnalysisRunRepository runs,
      AnalysisPipelineService pipeline,
      ArtifactStorage storage,
      JdbcClient jdbc,
      Path tempDir)
      throws Exception {
    return seed(users, projects, snapshots, runs, pipeline, storage, jdbc, tempDir, true, null);
  }

  static Seed seedSucceededWithFixture(
      AppUserRepository users,
      ProjectRepository projects,
      SnapshotRepository snapshots,
      AnalysisRunRepository runs,
      AnalysisPipelineService pipeline,
      ArtifactStorage storage,
      JdbcClient jdbc,
      Path tempDir,
      Path fixtureRoot)
      throws Exception {
    return seed(
        users, projects, snapshots, runs, pipeline, storage, jdbc, tempDir, true, fixtureRoot);
  }

  private static Seed seed(
      AppUserRepository users,
      ProjectRepository projects,
      SnapshotRepository snapshots,
      AnalysisRunRepository runs,
      AnalysisPipelineService pipeline,
      ArtifactStorage storage,
      JdbcClient jdbc,
      Path tempDir,
      boolean succeeded,
      Path fixtureRoot)
      throws Exception {
    Instant now = Instant.now();
    UUID userId = UUID.randomUUID();
    UUID projectId = UUID.randomUUID();
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    String email = "ai-" + userId + "@example.com";
    users.save(new AppUser(userId, email, "Owner", "local:" + email, now));
    projects.save(new Project(projectId, userId, "IA", now));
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
    if (succeeded) {
      String factsJson = RuleFactsDemo.factsJson(tempDir.resolve("facts-" + runId + ".json"));
      if (!pipeline.run(runId, factsJson).success()) {
        throw new IllegalStateException("pipeline de seed falhou");
      }
      Path snapshotDir = storage.root().resolve("snapshots").resolve(snapshotId.toString());
      Files.createDirectories(snapshotDir);
      if (fixtureRoot != null) {
        copyFixtureSnapshot(fixtureRoot, snapshotDir);
      } else {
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
      }
    }
    return new Seed(userId, projectId, snapshotId, runId, email);
  }

  private static void copyFixtureSnapshot(Path fixtureRoot, Path snapshotDir) throws Exception {
    if (!Files.isDirectory(fixtureRoot)) {
      throw new IllegalStateException("fixture de snapshot ausente: " + fixtureRoot);
    }
    try (Stream<Path> walk = Files.walk(fixtureRoot)) {
      for (Path source : walk.filter(Files::isRegularFile).toList()) {
        Path target = snapshotDir.resolve(fixtureRoot.relativize(source));
        Files.createDirectories(target.getParent());
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
      }
    }
  }

  static final class TestClient {
    private final int port;
    private final ObjectMapper mapper;
    private final CookieManager cookies = new CookieManager();
    private final HttpClient http;

    TestClient(int port, ObjectMapper mapper) {
      this.port = port;
      this.mapper = mapper;
      cookies.setCookiePolicy(CookiePolicy.ACCEPT_ALL);
      this.http = HttpClient.newBuilder().cookieHandler(cookies).build();
    }

    static TestClient login(int port, String email, ObjectMapper mapper) throws Exception {
      TestClient client = new TestClient(port, mapper);
      HttpResponse<String> response =
          client.post(
              "/api/auth/local-login",
              Map.of("email", email, "displayName", "Owner"),
              null);
      if (response.statusCode() != 200) {
        throw new IllegalStateException("login local falhou: " + response.statusCode());
      }
      return client;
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
      String jsonBody = body == null ? null : mapper.writeValueAsString(body);
      return postRaw(path, jsonBody, csrf);
    }

    HttpResponse<String> postRaw(String path, String body, String csrf) throws Exception {
      HttpRequest.Builder builder =
          HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
              .header("Accept", "application/json")
              .header("Content-Type", "application/json");
      if (csrf != null) builder.header("X-XSRF-TOKEN", csrf);
      if (body == null) {
        builder.POST(HttpRequest.BodyPublishers.noBody());
      } else {
        builder.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
      }
      return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    String csrf() throws Exception {
      HttpResponse<String> me = get("/api/auth/me");
      if (me.statusCode() != 200) throw new IllegalStateException("me falhou");
      String token = cookie("XSRF-TOKEN");
      if (token == null || token.isBlank()) throw new IllegalStateException("csrf ausente");
      return token;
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
