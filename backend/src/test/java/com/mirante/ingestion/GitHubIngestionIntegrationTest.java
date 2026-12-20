package com.mirante.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.entity.Snapshot;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"app.ingestion.limits.max-tarball-bytes=4096"})
@ActiveProfiles("test")
@Import(GitHubIngestionIntegrationTest.FakeTransportConfig.class)
class GitHubIngestionIntegrationTest {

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
  }

  @LocalServerPort private int port;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcClient jdbc;
  @Autowired ArtifactStorage storage;
  @Autowired SnapshotRepository snapshots;
  @Autowired AnalysisRunRepository runs;
  @Autowired GitHubIngestionService ingestion;
  @Autowired FakeGitHubTransport transport;

  @BeforeEach
  void resetTransport() {
    jdbc.sql("DELETE FROM analysis_run WHERE status IN ('queued', 'running')").update();
    transport.reset();
  }

  @Test
  void submitEndpointStoresPendingSnapshotAndIngestionPublishesReady() throws Exception {
    TestClient client = new TestClient();
    login(client, "gh-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(client);
    UUID projectId = createProject(client, csrf, "GitHub");

    byte[] tarGz =
        tarGzBytes(
            out -> {
              addDir(out, "repo-sha/");
              addFile(out, "repo-sha/pom.xml", "<project/>".getBytes(StandardCharsets.UTF_8));
              addFile(out, "repo-sha/src/App.java", "class App {}".getBytes(StandardCharsets.UTF_8));
              addFile(out, "repo-sha/inner.zip", new byte[] {'P', 'K', 3, 4});
              addFile(
                  out,
                  "repo-sha/lfs.bin",
                  "version https://git-lfs.github.com/spec/v1\noid sha256:x\n"
                      .getBytes(StandardCharsets.UTF_8));
            });
    assertThat(tarGz.length).isLessThan(4096);

    JsonNode submission =
        submitGithub(
            client,
            projectId,
            "https://github.com/octo/Hello/tree/feature/x",
            csrf);
    UUID snapshotId = UUID.fromString(submission.path("snapshotId").asString());
    UUID runId = UUID.fromString(submission.path("runId").asString());
    assertThat(submission.path("status").asString()).isEqualTo("queued");

    Snapshot pending = snapshots.findById(snapshotId).orElseThrow();
    assertThat(pending.status).isEqualTo("pending");
    assertThat(pending.sourceType).isEqualTo("github");
    assertThat(pending.sourceRef).isEqualTo("https://github.com/octo/Hello/tree/feature/x");
    assertThat(pending.contentRef).isEqualTo("https://github.com/octo/Hello/tree/feature/x");
    assertThat(pending.contentHash).isNull();
    assertThat(pending.rootPath).isEqualTo("snapshots/" + snapshotId);
    assertThat(runs.findById(runId).orElseThrow().status).isEqualTo("queued");
    assertThat(transport.requests).isEmpty();
    assertThat(storage.githubTarballStagingFile(snapshotId)).doesNotExist();

    transport.enqueueJson(200, "[{\"sha\":\"" + COMMIT_SHA + "\"}]");
    transport.enqueueBytes(200, tarGz);
    ArchiveExtractionResult result = ingestion.ingest(snapshotId, runId);

    assertThat(result.files()).isEqualTo(2);
    assertThat(result.diagnostics())
        .extracting(ArchiveDiagnostic::code)
        .containsExactly("NESTED_ARCHIVE_IGNORED", "LFS_POINTER_IGNORED");
    Snapshot ready = snapshots.findById(snapshotId).orElseThrow();
    assertThat(ready.status).isEqualTo("ready");
    assertThat(ready.contentHash).isEqualTo(sha256(tarGz));
    assertThat(ready.sourceRef)
        .isEqualTo("https://github.com/octo/Hello/commit/" + COMMIT_SHA);
    assertThat(ready.contentRef)
        .isEqualTo("https://codeload.github.com/octo/Hello/tar.gz/" + COMMIT_SHA);
    assertThat(runs.findById(runId).orElseThrow().status).isEqualTo("queued");

    Path snapshotDir = storage.snapshotDirectory(snapshotId);
    assertThat(Files.readString(snapshotDir.resolve("pom.xml"))).isEqualTo("<project/>");
    assertThat(Files.readString(snapshotDir.resolve("src/App.java"))).isEqualTo("class App {}");
    assertThat(snapshotDir.resolve("inner.zip")).doesNotExist();
    assertThat(snapshotDir.resolve("lfs.bin")).doesNotExist();
    assertThat(storage.githubTarballStagingFile(snapshotId)).doesNotExist();
    assertThat(storage.extractionStagingDirectory(snapshotId)).doesNotExist();

    assertThat(transport.requests).hasSize(2);
    assertThat(transport.requests.get(0).toString())
        .isEqualTo(
            "https://api.github.com/repos/octo/Hello/commits?sha=feature%2Fx&per_page=1");
    assertThat(transport.requests.get(1).toString())
        .isEqualTo("https://codeload.github.com/octo/Hello/tar.gz/" + COMMIT_SHA);
    assertThat(transport.headers.get(0))
        .containsEntry("Accept", "application/vnd.github+json")
        .containsEntry("User-Agent", "mirante")
        .doesNotContainKey("Authorization");
    assertThat(transport.headers.get(1))
        .containsEntry("Accept", "application/octet-stream")
        .doesNotContainKey("Authorization");

    List<Map<String, String>> diagnostics =
        jdbc.sql(
                """
                SELECT code, severity, producer_id, producer_version, path
                FROM diagnostic
                WHERE run_id = :runId AND producer_id = 'ingestion'
                ORDER BY id
                """)
            .param("runId", runId)
            .query(
                (rs, rowNum) ->
                    Map.of(
                        "code", rs.getString("code"),
                        "severity", rs.getString("severity"),
                        "producer_id", rs.getString("producer_id"),
                        "producer_version", rs.getString("producer_version"),
                        "path", rs.getString("path")))
            .list();
    assertThat(diagnostics)
        .extracting(row -> row.get("code"))
        .containsExactly("NESTED_ARCHIVE_IGNORED", "LFS_POINTER_IGNORED");
  }

  @Test
  void submitEndpointValidatesAuthCsrfOwnershipUrlAndJson() throws Exception {
    TestClient anonymous = new TestClient();
    UUID randomProject = UUID.randomUUID();
    assertError(
        anonymous.post(
            "/api/projects/" + randomProject + "/snapshots/github",
            Map.of("url", "https://github.com/octo/Hello"),
            null),
        401,
        "UNAUTHENTICATED");

    TestClient alice = new TestClient();
    login(alice, "gh-alice-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Validação");

    assertError(
        alice.post(
            "/api/projects/" + projectId + "/snapshots/github",
            Map.of("url", "https://github.com/octo/Hello"),
            null),
        403,
        "CSRF_INVALID");
    assertError(
        alice.post(
            "/api/projects/" + projectId + "/snapshots/github",
            Map.of("url", "https://github.com/octo/Hello"),
            "wrong"),
        403,
        "CSRF_INVALID");

    for (String invalid :
        List.of(
            "http://github.com/octo/Hello",
            "https://gitlab.com/octo/Hello",
            "https://github.com/octo/Hello?x=1",
            "https://github.com/octo/Hello/tree/../x",
            " ")) {
      assertError(
          alice.post(
              "/api/projects/" + projectId + "/snapshots/github",
              Map.of("url", invalid),
              csrf),
          400,
          "INVALID_GITHUB_URL");
    }
    assertError(
        alice.post(
            "/api/projects/" + projectId + "/snapshots/github", Map.of(), csrf),
        400,
        "INVALID_GITHUB_URL");
    assertError(
        alice.postRaw(
            "/api/projects/" + projectId + "/snapshots/github", "{", csrf),
        400,
        "INVALID_PARAMETER");

    TestClient bob = new TestClient();
    login(bob, "gh-bob-" + UUID.randomUUID() + "@example.com");
    assertError(
        bob.post(
            "/api/projects/" + projectId + "/snapshots/github",
            Map.of("url", "https://github.com/octo/Hello"),
            csrf(bob)),
        404,
        "PROJECT_NOT_FOUND");

    assertThat(
            jdbc.sql("SELECT count(*) FROM snapshot WHERE project_id = :projectId")
                .param("projectId", projectId)
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  void redirectsAreValidatedAndAllowlisted() throws Exception {
    TestClient client = new TestClient();
    login(client, "gh-redirect-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(client);
    UUID projectId = createProject(client, csrf, "Redirects");

    JsonNode blocked = submitGithub(client, projectId, "https://github.com/octo/Hello", csrf);
    UUID blockedSnapshot = UUID.fromString(blocked.path("snapshotId").asString());
    UUID blockedRun = UUID.fromString(blocked.path("runId").asString());
    transport.enqueueRedirect("https://evil.example/repos/octo/Hello/commits");
    assertIngestionFailure(blockedSnapshot, blockedRun, "GITHUB_REDIRECT_INVALID");
    assertThat(transport.requests).hasSize(1);

    transport.reset();
    JsonNode httpRedirect = submitGithub(client, projectId, "https://github.com/octo/Thing", csrf);
    transport.enqueueRedirect("http://api.github.com/repos/octo/Thing/commits");
    assertIngestionFailure(
        UUID.fromString(httpRedirect.path("snapshotId").asString()),
        UUID.fromString(httpRedirect.path("runId").asString()),
        "GITHUB_REDIRECT_INVALID");
    assertThat(transport.requests).hasSize(1);

    transport.reset();
    JsonNode loop = submitGithub(client, projectId, "https://github.com/octo/Loop", csrf);
    for (int i = 0; i < 4; i++) {
      transport.enqueueRedirect("https://api.github.com/repos/octo/Loop/commits");
    }
    assertIngestionFailure(
        UUID.fromString(loop.path("snapshotId").asString()),
        UUID.fromString(loop.path("runId").asString()),
        "GITHUB_REDIRECT_INVALID");
    assertThat(transport.requests).hasSize(4);

    transport.reset();
    byte[] tarGz =
        tarGzBytes(out -> addFile(out, "repo-sha/pom.xml", new byte[] {1}));
    JsonNode allowed = submitGithub(client, projectId, "https://github.com/octo/Ok", csrf);
    UUID allowedSnapshot = UUID.fromString(allowed.path("snapshotId").asString());
    UUID allowedRun = UUID.fromString(allowed.path("runId").asString());
    transport.enqueueJson(200, "[{\"sha\":\"" + COMMIT_SHA + "\"}]");
    transport.enqueueRedirect(
        "https://codeload.github.com/octo/Ok/tar.gz/" + COMMIT_SHA);
    transport.enqueueBytes(200, tarGz);
    ArchiveExtractionResult result = ingestion.ingest(allowedSnapshot, allowedRun);
    assertThat(result.files()).isEqualTo(1);
    assertThat(transport.requests).hasSize(3);
    assertThat(snapshots.findById(allowedSnapshot).orElseThrow().status).isEqualTo("ready");
  }

  @Test
  void metadataTarballAndNetworkErrorsMapToStableCodesAndCleanup() throws Exception {
    TestClient client = new TestClient();
    login(client, "gh-errors-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(client);
    UUID projectId = createProject(client, csrf, "Erros");

    record Case(String label, Runnable setup, String code) {}
    List<Case> cases =
        List.of(
            new Case(
                "metadata 404",
                () -> transport.enqueueJson(404, "{}"),
                "REPOSITORY_NOT_FOUND"),
            new Case(
                "metadata 409",
                () -> transport.enqueueJson(409, "{}"),
                "REPOSITORY_NOT_FOUND"),
            new Case(
                "metadata 403",
                () -> transport.enqueueJson(403, "{}"),
                "REPOSITORY_NOT_FOUND"),
            new Case(
                "metadata 403 rate limit",
                () -> transport.enqueueRateLimited403(),
                "GITHUB_REQUEST_FAILED"),
            new Case(
                "metadata 429",
                () -> transport.enqueueJson(429, "{}"),
                "GITHUB_REQUEST_FAILED"),
            new Case(
                "metadata 500",
                () -> transport.enqueueJson(500, "{}"),
                "GITHUB_REQUEST_FAILED"),
            new Case(
                "metadata invalid json",
                () -> transport.enqueueJson(200, "{"),
                "GITHUB_REQUEST_FAILED"),
            new Case(
                "metadata empty array",
                () -> transport.enqueueJson(200, "[]"),
                "REPOSITORY_NOT_FOUND"),
            new Case(
                "metadata invalid sha",
                () -> transport.enqueueJson(200, "[{\"sha\":\"abc\"}]"),
                "GITHUB_REQUEST_FAILED"),
            new Case(
                "metadata network",
                () -> transport.enqueueFailure(new IOException("falha")),
                "GITHUB_REQUEST_FAILED"),
            new Case(
                "tarball 404",
                () -> {
                  transport.enqueueJson(200, "[{\"sha\":\"" + COMMIT_SHA + "\"}]");
                  transport.enqueueJson(404, "{}");
                },
                "REPOSITORY_NOT_FOUND"),
            new Case(
                "tarball 500",
                () -> {
                  transport.enqueueJson(200, "[{\"sha\":\"" + COMMIT_SHA + "\"}]");
                  transport.enqueueJson(500, "{}");
                },
                "GITHUB_REQUEST_FAILED"),
            new Case(
                "tarball too large",
                () -> {
                  transport.enqueueJson(200, "[{\"sha\":\"" + COMMIT_SHA + "\"}]");
                  transport.enqueueBytes(200, new byte[4097]);
                },
                "TARBALL_TOO_LARGE"),
            new Case(
                "tarball invalid",
                () -> {
                  transport.enqueueJson(200, "[{\"sha\":\"" + COMMIT_SHA + "\"}]");
                  transport.enqueueBytes(200, "not-a-tarball".getBytes(StandardCharsets.UTF_8));
                },
                "TARBALL_INVALID"),
            new Case(
                "tarball empty",
                () -> {
                  transport.enqueueJson(200, "[{\"sha\":\"" + COMMIT_SHA + "\"}]");
                  transport.enqueueBytes(200, new byte[0]);
                },
                "TARBALL_INVALID"));

    for (Case testCase : cases) {
      transport.reset();
      JsonNode submission =
          submitGithub(client, projectId, "https://github.com/octo/Case", csrf);
      UUID snapshotId = UUID.fromString(submission.path("snapshotId").asString());
      UUID runId = UUID.fromString(submission.path("runId").asString());
      testCase.setup().run();
      assertIngestionFailure(snapshotId, runId, testCase.code());
    }
  }

  private void assertIngestionFailure(UUID snapshotId, UUID runId, String expectedCode) {
    assertThatThrownBy(() -> ingestion.ingest(snapshotId, runId))
        .isInstanceOfSatisfying(
            IngestionException.class,
            error -> assertThat(error.code()).isEqualTo(expectedCode));
    assertThat(snapshots.findById(snapshotId).orElseThrow().status).isEqualTo("failed");
    assertThat(storage.githubTarballStagingFile(snapshotId)).doesNotExist();
    assertThat(storage.extractionStagingDirectory(snapshotId)).doesNotExist();
    assertThat(storage.snapshotDirectory(snapshotId)).doesNotExist();
    assertThat(runs.findById(runId).orElseThrow().status).isEqualTo("queued");
    jdbc.sql(
            """
            UPDATE analysis_run
            SET status = 'failed', stage = 'failed', finished_at = now(), updated_at = now()
            WHERE id = :id
            """)
        .param("id", runId)
        .update();
  }

  private JsonNode submitGithub(
      TestClient client, UUID projectId, String url, String csrf) throws Exception {
    HttpResponse<String> response =
        client.post(
            "/api/projects/" + projectId + "/snapshots/github",
            Map.of("url", url),
            csrf);
    assertThat(response.statusCode()).isEqualTo(202);
    JsonNode body = json(response);
    assertThat(body.path("status").asString()).isEqualTo("queued");
    return body;
  }

  private void login(TestClient client, String email) throws Exception {
    HttpResponse<String> response =
        client.post(
            "/api/auth/local-login",
            Map.of("email", email, "displayName", "GitHub User"),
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
        .doesNotContain("at com.");
  }

  private byte[] tarGzBytes(TarWriter writer) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (OutputStream file = bytes;
        GzipCompressorOutputStream gzip = new GzipCompressorOutputStream(file);
        TarArchiveOutputStream tar = new TarArchiveOutputStream(gzip)) {
      tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
      writer.write(tar);
    }
    return bytes.toByteArray();
  }

  private static void addDir(TarArchiveOutputStream tar, String name) throws IOException {
    TarArchiveEntry entry = new TarArchiveEntry(name, true);
    entry.setMode(0040755);
    entry.setSize(0);
    tar.putArchiveEntry(entry);
    tar.closeArchiveEntry();
  }

  private static void addFile(TarArchiveOutputStream tar, String name, byte[] data)
      throws IOException {
    TarArchiveEntry entry = new TarArchiveEntry(name);
    entry.setMode(0100644);
    entry.setSize(data.length);
    tar.putArchiveEntry(entry);
    if (data.length > 0) tar.write(data);
    tar.closeArchiveEntry();
  }

  private static String sha256(byte[] bytes) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  private static final class FakeGitHubTransport implements GitHubTransport {
    private final Deque<Object> queue = new ArrayDeque<>();
    private final List<URI> requests = new ArrayList<>();
    private final List<Map<String, String>> headers = new ArrayList<>();

    void reset() {
      queue.clear();
      requests.clear();
      headers.clear();
    }

    void enqueue(GitHubResponse response) {
      queue.add(response);
    }

    void enqueueFailure(IOException failure) {
      queue.add(failure);
    }

    void enqueueJson(int status, String body) {
      Map<String, List<String>> responseHeaders = new HashMap<>();
      responseHeaders.put("Content-Type", List.of("application/json"));
      enqueue(
          new GitHubResponse(
              status,
              responseHeaders,
              new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8))));
    }

    void enqueueRateLimited403() {
      Map<String, List<String>> responseHeaders = new HashMap<>();
      responseHeaders.put("X-RateLimit-Remaining", List.of("0"));
      enqueue(
          new GitHubResponse(
              403,
              responseHeaders,
              new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8))));
    }

    void enqueueBytes(int status, byte[] body) {
      Map<String, List<String>> responseHeaders = new HashMap<>();
      responseHeaders.put("Content-Type", List.of("application/octet-stream"));
      enqueue(
          new GitHubResponse(
              status, responseHeaders, new ByteArrayInputStream(body)));
    }

    void enqueueRedirect(String location) {
      Map<String, List<String>> responseHeaders = new HashMap<>();
      responseHeaders.put("Location", List.of(location));
      enqueue(
          new GitHubResponse(
              302, responseHeaders, new ByteArrayInputStream(new byte[0])));
    }

    @Override
    public GitHubResponse get(URI uri, Map<String, String> requestHeaders)
        throws IOException {
      requests.add(uri);
      headers.add(new HashMap<>(requestHeaders));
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

    String cookie(String name) {
      return cookies.getCookieStore().getCookies().stream()
          .filter(cookie -> cookie.getName().equals(name))
          .map(java.net.HttpCookie::getValue)
          .findFirst()
          .orElse(null);
    }
  }

  @FunctionalInterface
  private interface TarWriter {
    void write(TarArchiveOutputStream out) throws IOException;
  }
}
