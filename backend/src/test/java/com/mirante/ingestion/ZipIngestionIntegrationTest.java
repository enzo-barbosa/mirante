package com.mirante.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.support.PostgresTestSupport;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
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
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
class ZipIngestionIntegrationTest {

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
  @Autowired SnapshotIngestionService ingestion;

  @BeforeEach
  void clearActiveRuns() {
    jdbc.sql("DELETE FROM analysis_run WHERE status IN ('queued', 'running')").update();
  }

  @Test
  void uploadZipCreatesPendingSnapshotAndIngestionPublishesReadyWithDiagnostics() throws Exception {
    TestClient alice = new TestClient();
    login(alice, "zip-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Projeto ZIP");

    byte[] large = new byte[2 * 1024 * 1024 + 1];
    new Random(42).nextBytes(large);
    byte[] zip =
        zipBytes(
            out -> {
              addFile(out, "pom.xml", "<project/>".getBytes(StandardCharsets.UTF_8));
              addFile(out, "src/App.java", "class App {}".getBytes(StandardCharsets.UTF_8));
              addFile(out, "inner.zip", "ignorado".getBytes(StandardCharsets.UTF_8));
              addFile(out, "big.bin", large);
            });

    HttpResponse<String> response = alice.uploadZip(projectId, "Projeto.zip", zip, csrf, true);
    assertThat(response.statusCode()).isEqualTo(202);
    JsonNode body = json(response);
    UUID snapshotId = UUID.fromString(body.path("snapshotId").asString());
    UUID runId = UUID.fromString(body.path("runId").asString());
    assertThat(body.path("status").asString()).isEqualTo("queued");

    String sha = sha256(zip);
    Snapshot snapshot = snapshots.findById(snapshotId).orElseThrow();
    assertThat(snapshot.projectId).isEqualTo(projectId);
    assertThat(snapshot.sourceType).isEqualTo("zip");
    assertThat(snapshot.sourceRef).isEqualTo("Projeto.zip");
    assertThat(snapshot.contentRef).isEqualTo("zip:" + sha);
    assertThat(snapshot.contentHash).isEqualTo(sha);
    assertThat(snapshot.status).isEqualTo("pending");
    assertThat(snapshot.rootPath).isEqualTo("snapshots/" + snapshotId);
    AnalysisRun run = runs.findById(runId).orElseThrow();
    assertThat(run.snapshotId).isEqualTo(snapshotId);
    assertThat(run.status).isEqualTo("queued");
    assertThat(run.progress).isZero();

    Path staging = storage.zipStagingFile(snapshotId);
    assertThat(staging).exists();
    assertThat(Files.readAllBytes(staging)).isEqualTo(zip);
    assertThat(storage.snapshotDirectory(snapshotId)).doesNotExist();

    ArchiveExtractionResult result = ingestion.ingest(snapshotId, runId);

    assertThat(result.files()).isEqualTo(2);
    assertThat(result.extractedBytes())
        .isEqualTo("<project/>".length() + "class App {}".length());
    assertThat(result.diagnostics())
        .extracting(ArchiveDiagnostic::code)
        .containsExactlyInAnyOrder("NESTED_ARCHIVE_IGNORED", "FILE_TOO_LARGE");
    assertThat(snapshots.findById(snapshotId).orElseThrow().status).isEqualTo("ready");
    assertThat(runs.findById(runId).orElseThrow().status).isEqualTo("queued");
    Path snapshotDir = storage.snapshotDirectory(snapshotId);
    assertThat(Files.readString(snapshotDir.resolve("pom.xml"))).isEqualTo("<project/>");
    assertThat(Files.readString(snapshotDir.resolve("src/App.java"))).isEqualTo("class App {}");
    assertThat(snapshotDir.resolve("inner.zip")).doesNotExist();
    assertThat(snapshotDir.resolve("big.bin")).doesNotExist();
    assertThat(staging).doesNotExist();
    assertThat(storage.extractionStagingDirectory(snapshotId)).doesNotExist();

    List<Map<String, String>> diagnostics =
        jdbc.sql(
                """
                SELECT code, severity, producer_id, producer_version, path, details::text AS details
                FROM diagnostic
                WHERE run_id = :runId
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
                        "path", rs.getString("path"),
                        "details", rs.getString("details")))
            .list();
    assertThat(diagnostics).hasSize(2);
    assertThat(diagnostics)
        .allSatisfy(
            diagnostic -> {
              assertThat(diagnostic.get("severity")).isEqualTo("warning");
              assertThat(diagnostic.get("producer_id")).isEqualTo("ingestion");
              assertThat(diagnostic.get("producer_version")).isEqualTo("1");
            });
    Map<String, String> largeDiagnostic =
        diagnostics.stream()
            .filter(row -> "FILE_TOO_LARGE".equals(row.get("code")))
            .findFirst()
            .orElseThrow();
    assertThat(largeDiagnostic.get("path")).isEqualTo("big.bin");
    assertThat(largeDiagnostic.get("details")).contains("\"maxBytes\"");
    assertThat(diagnostics)
        .anySatisfy(
            row -> {
              assertThat(row.get("code")).isEqualTo("NESTED_ARCHIVE_IGNORED");
              assertThat(row.get("path")).isEqualTo("inner.zip");
            });
  }

  @Test
  void uploadRejectsAnonymousWithoutCsrfForeignProjectMissingEmptyAndOversize()
      throws Exception {
    TestClient alice = new TestClient();
    login(alice, "alice-zip-" + UUID.randomUUID() + "@example.com");
    String aliceCsrf = csrf(alice);
    UUID aliceProject = createProject(alice, aliceCsrf, "Alice");
    byte[] zip =
        zipBytes(out -> addFile(out, "pom.xml", "<project/>".getBytes(StandardCharsets.UTF_8)));

    TestClient anonymous = new TestClient();
    assertError(
        anonymous.uploadZip(aliceProject, "a.zip", zip, null, true),
        401,
        "UNAUTHENTICATED");
    assertError(
        alice.uploadZip(aliceProject, "a.zip", zip, null, true), 403, "CSRF_INVALID");
    assertError(
        alice.uploadZip(aliceProject, "a.zip", zip, "wrong", true), 403, "CSRF_INVALID");

    TestClient bob = new TestClient();
    login(bob, "bob-zip-" + UUID.randomUUID() + "@example.com");
    assertError(
        bob.uploadZip(aliceProject, "a.zip", zip, csrf(bob), true),
        404,
        "PROJECT_NOT_FOUND");

    assertError(
        alice.uploadZip(aliceProject, null, new byte[0], aliceCsrf, false),
        400,
        "INVALID_PARAMETER");
    assertError(
        alice.uploadZip(aliceProject, "empty.zip", new byte[0], aliceCsrf, true),
        400,
        "INVALID_PARAMETER");
    assertError(
        alice.uploadZip(aliceProject, "big.zip", new byte[10 * 1024 * 1024 + 1], aliceCsrf, true),
        413,
        "ZIP_TOO_LARGE");

    assertThat(
            jdbc.sql("SELECT count(*) FROM snapshot WHERE project_id = :projectId")
                .param("projectId", aliceProject)
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  void ingestionFailureMarksSnapshotFailedAndCleansStagingAndPartialFiles() throws Exception {
    TestClient alice = new TestClient();
    login(alice, "fail-zip-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Falhas");

    HttpResponse<String> corruptUpload =
        alice.uploadZip(
            projectId,
            "corrupt.zip",
            "not-a-zip".getBytes(StandardCharsets.UTF_8),
            csrf,
            true);
    assertThat(corruptUpload.statusCode()).isEqualTo(202);
    UUID corruptSnapshot = UUID.fromString(json(corruptUpload).path("snapshotId").asString());
    UUID corruptRun = UUID.fromString(json(corruptUpload).path("runId").asString());

    assertThatThrownBy(() -> ingestion.ingest(corruptSnapshot, corruptRun))
        .isInstanceOfSatisfying(
            IngestionException.class,
            error -> assertThat(error.code()).isEqualTo("ZIP_INVALID"));
    assertThat(snapshots.findById(corruptSnapshot).orElseThrow().status).isEqualTo("failed");
    assertThat(storage.zipStagingFile(corruptSnapshot)).doesNotExist();
    assertThat(storage.extractionStagingDirectory(corruptSnapshot)).doesNotExist();
    assertThat(storage.snapshotDirectory(corruptSnapshot)).doesNotExist();
    finishRunAsFailed(corruptRun);

    byte[] traversalZip =
        zipBytes(out -> addFile(out, "../evil.txt", "malicioso".getBytes(StandardCharsets.UTF_8)));
    HttpResponse<String> traversalUpload =
        alice.uploadZip(projectId, "traversal.zip", traversalZip, csrf, true);
    assertThat(traversalUpload.statusCode()).isEqualTo(202);
    UUID traversalSnapshot =
        UUID.fromString(json(traversalUpload).path("snapshotId").asString());
    UUID traversalRun = UUID.fromString(json(traversalUpload).path("runId").asString());

    assertThatThrownBy(() -> ingestion.ingest(traversalSnapshot, traversalRun))
        .isInstanceOfSatisfying(
            IngestionException.class,
            error -> assertThat(error.code()).isEqualTo("UNSAFE_ARCHIVE_ENTRY"));
    assertThat(snapshots.findById(traversalSnapshot).orElseThrow().status).isEqualTo("failed");
    assertThat(storage.zipStagingFile(traversalSnapshot)).doesNotExist();
    assertThat(storage.extractionStagingDirectory(traversalSnapshot)).doesNotExist();
    assertThat(storage.snapshotDirectory(traversalSnapshot)).doesNotExist();
    assertThat(storage.root().resolve("evil.txt")).doesNotExist();
    assertThat(storage.root().resolve("snapshots").resolve("evil.txt")).doesNotExist();
  }

  @Test
  void deletingProjectAlsoRemovesPendingUploadStaging() throws Exception {
    TestClient alice = new TestClient();
    login(alice, "del-zip-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Excluir staging");
    byte[] zip =
        zipBytes(out -> addFile(out, "pom.xml", "<project/>".getBytes(StandardCharsets.UTF_8)));
    HttpResponse<String> upload = alice.uploadZip(projectId, "a.zip", zip, csrf, true);
    assertThat(upload.statusCode()).isEqualTo(202);
    UUID snapshotId = UUID.fromString(json(upload).path("snapshotId").asString());
    assertThat(storage.zipStagingFile(snapshotId)).exists();

    HttpResponse<String> deleted = alice.delete("/api/projects/" + projectId, csrf);
    assertThat(deleted.statusCode()).isEqualTo(204);
    assertThat(snapshots.findById(snapshotId)).isEmpty();
    assertThat(storage.zipStagingFile(snapshotId)).doesNotExist();
    assertThat(storage.extractionStagingDirectory(snapshotId)).doesNotExist();
    assertThat(storage.snapshotDirectory(snapshotId)).doesNotExist();
  }

  private void finishRunAsFailed(UUID runId) {
    jdbc.sql(
            """
            UPDATE analysis_run
            SET status = 'failed', stage = 'failed', finished_at = now(), updated_at = now()
            WHERE id = :id
            """)
        .param("id", runId)
        .update();
  }

  private void login(TestClient client, String email) throws Exception {
    HttpResponse<String> response =
        client.post(
            "/api/auth/local-login",
            Map.of("email", email, "displayName", "ZIP User"),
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

  private byte[] zipBytes(ZipWriter writer) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ZipArchiveOutputStream out = new ZipArchiveOutputStream(bytes)) {
      out.setEncoding(StandardCharsets.UTF_8.name());
      writer.write(out);
    }
    return bytes.toByteArray();
  }

  private static void addFile(ZipArchiveOutputStream out, String name, byte[] data)
      throws IOException {
    ZipArchiveEntry entry = new ZipArchiveEntry(name);
    entry.setUnixMode(0100644);
    out.putArchiveEntry(entry);
    if (data.length > 0) out.write(data);
    out.closeArchiveEntry();
  }

  private static String sha256(byte[] bytes) throws Exception {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    return HexFormat.of().formatHex(digest.digest(bytes));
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

    HttpResponse<String> delete(String path, String csrf) throws Exception {
      HttpRequest.Builder builder =
          HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
              .header("Accept", "application/json")
              .DELETE();
      if (csrf != null) builder.header("X-XSRF-TOKEN", csrf);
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

  @FunctionalInterface
  private interface ZipWriter {
    void write(ZipArchiveOutputStream out) throws IOException;
  }
}
