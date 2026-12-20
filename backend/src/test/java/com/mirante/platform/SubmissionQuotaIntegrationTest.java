package com.mirante.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.persistence.ArtifactStorage;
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
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Stream;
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

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"app.limits.max-storage-bytes-per-user=4096"})
@ActiveProfiles("test")
class SubmissionQuotaIntegrationTest {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
  }

  @LocalServerPort private int port;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcClient jdbc;
  @Autowired ArtifactStorage storage;

  @BeforeEach
  void clearActiveRuns() {
    jdbc.sql("DELETE FROM analysis_run WHERE status IN ('queued', 'running')").update();
  }

  @Test
  void activeRunLimitAppliesToZipAndGithubAndReleasesWhenRunIsTerminal() throws Exception {
    TestClient alice = new TestClient();
    login(alice, "quota-active-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Quota ativa");
    byte[] smallZip = zipBytes(Map.of("pom.xml", "<project/>".getBytes(StandardCharsets.UTF_8)));

    JsonNode first = uploadOk(alice, csrf, projectId, smallZip);
    UUID firstRunId = UUID.fromString(first.path("runId").asString());
    assertError(
        alice.uploadZip(projectId, "second.zip", smallZip, csrf, true),
        409,
        "ACTIVE_RUN_LIMIT_REACHED");
    assertError(
        alice.post(
            "/api/projects/" + projectId + "/snapshots/github",
            Map.of("url", "https://github.com/octo/Active"),
            csrf),
        409,
        "ACTIVE_RUN_LIMIT_REACHED");
    assertThat(snapshotCount(projectId)).isEqualTo(1);

    jdbc.sql(
            """
            UPDATE analysis_run
            SET status = 'failed', stage = 'failed', finished_at = now(), updated_at = now()
            WHERE id = :id
            """)
        .param("id", firstRunId)
        .update();
    HttpResponse<String> github =
        alice.post(
            "/api/projects/" + projectId + "/snapshots/github",
            Map.of("url", "https://github.com/octo/Active"),
            csrf);
    assertThat(github.statusCode()).isEqualTo(202);
    UUID githubRunId = UUID.fromString(json(github).path("runId").asString());
    jdbc.sql(
            "UPDATE analysis_run SET status = 'running', stage = 'ingesting' WHERE id = :id")
        .param("id", githubRunId)
        .update();

    assertError(
        alice.uploadZip(projectId, "third.zip", smallZip, csrf, true),
        409,
        "ACTIVE_RUN_LIMIT_REACHED");
  }

  @Test
  void queueFullReturns429AndDoesNotLeaveUploadStaging() throws Exception {
    for (int i = 0; i < 10; i++) {
      seedQueuedRun();
    }
    TestClient alice = new TestClient();
    login(alice, "quota-queue-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Fila cheia");
    long stagingBefore = stagingEntryCount();
    byte[] smallZip = zipBytes(Map.of("pom.xml", "<project/>".getBytes(StandardCharsets.UTF_8)));

    assertError(
        alice.uploadZip(projectId, "queued.zip", smallZip, csrf, true), 429, "QUEUE_FULL");
    assertError(
        alice.post(
            "/api/projects/" + projectId + "/snapshots/github",
            Map.of("url", "https://github.com/octo/Queued"),
            csrf),
        429,
        "QUEUE_FULL");

    assertThat(snapshotCount(projectId)).isZero();
    assertThat(stagingEntryCount()).isEqualTo(stagingBefore);
  }

  @Test
  void storageLimitRejectsZipAndGithubAndCleansStaging() throws Exception {
    TestClient alice = new TestClient();
    login(alice, "quota-storage-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Armazenamento");
    byte[] random = new byte[5000];
    new Random(7).nextBytes(random);
    byte[] zipOverLimit = zipBytes(Map.of("big.bin", random));
    assertThat(zipOverLimit.length).isGreaterThan(4096);
    long stagingBefore = stagingEntryCount();

    assertError(
        alice.uploadZip(projectId, "big.zip", zipOverLimit, csrf, true),
        409,
        "STORAGE_LIMIT_REACHED");
    assertThat(snapshotCount(projectId)).isZero();
    assertThat(stagingEntryCount()).isEqualTo(stagingBefore);

    UUID seededSnapshot = seedReadySnapshot(projectId, 4096);
    assertError(
        alice.post(
            "/api/projects/" + projectId + "/snapshots/github",
            Map.of("url", "https://github.com/octo/Big"),
            csrf),
        409,
        "STORAGE_LIMIT_REACHED");
    assertThat(snapshotCount(projectId)).isEqualTo(1);
    assertThat(storage.snapshotDirectory(seededSnapshot)).isDirectory();
  }

  private void seedQueuedRun() {
    UUID userId = UUID.randomUUID();
    UUID projectId = UUID.randomUUID();
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Instant now = Instant.now();
    String email = "queue-seed-" + userId + "@example.com";
    jdbc.sql(
            "INSERT INTO app_user (id, email, display_name, created_at) VALUES (:id, :email, 'Queue', :now)")
        .param("id", userId)
        .param("email", email)
        .param("now", Timestamp.from(now))
        .update();
    jdbc.sql("INSERT INTO project (id, owner_id, name, created_at) VALUES (:id, :owner, 'Seed', :now)")
        .param("id", projectId)
        .param("owner", userId)
        .param("now", Timestamp.from(now))
        .update();
    jdbc.sql(
            """
            INSERT INTO snapshot
              (id, project_id, source_type, source_ref, content_ref, content_hash, status,
               root_path, created_at, updated_at)
            VALUES (:id, :projectId, 'zip', 'seed.zip', 'zip:seed', 'seed', 'ready',
                    :rootPath, :now, :now)
            """)
        .param("id", snapshotId)
        .param("projectId", projectId)
        .param("rootPath", "snapshots/" + snapshotId)
        .param("now", Timestamp.from(now))
        .update();
    jdbc.sql(
            """
            INSERT INTO analysis_run
              (id, snapshot_id, status, stage, progress, created_at, updated_at)
            VALUES (:id, :snapshotId, 'queued', 'queued', 0, :now, :now)
            """)
        .param("id", runId)
        .param("snapshotId", snapshotId)
        .param("now", Timestamp.from(now))
        .update();
  }

  private UUID seedReadySnapshot(UUID projectId, int bytes) throws IOException {
    UUID snapshotId = UUID.randomUUID();
    Instant now = Instant.now();
    jdbc.sql(
            """
            INSERT INTO snapshot
              (id, project_id, source_type, source_ref, content_ref, content_hash, status,
               root_path, created_at, updated_at)
            VALUES (:id, :projectId, 'zip', 'seed.zip', 'zip:seed', 'seed', 'ready',
                    :rootPath, :now, :now)
            """)
        .param("id", snapshotId)
        .param("projectId", projectId)
        .param("rootPath", "snapshots/" + snapshotId)
        .param("now", Timestamp.from(now))
        .update();
    Path dir = storage.snapshotDirectory(snapshotId);
    Files.createDirectories(dir);
    Files.write(dir.resolve("big.bin"), new byte[bytes]);
    return snapshotId;
  }

  private long snapshotCount(UUID projectId) {
    return jdbc.sql("SELECT count(*) FROM snapshot WHERE project_id = :projectId")
        .param("projectId", projectId)
        .query(Long.class)
        .single();
  }

  private long stagingEntryCount() throws IOException {
    Path dir = storage.ingestionStagingDirectory();
    if (!Files.isDirectory(dir)) return 0;
    try (Stream<Path> stream = Files.list(dir)) {
      return stream.count();
    }
  }

  private JsonNode uploadOk(TestClient client, String csrf, UUID projectId, byte[] zip)
      throws Exception {
    HttpResponse<String> response =
        client.uploadZip(projectId, "ok.zip", zip, csrf, true);
    assertThat(response.statusCode()).isEqualTo(202);
    return json(response);
  }

  private void login(TestClient client, String email) throws Exception {
    HttpResponse<String> response =
        client.post(
            "/api/auth/local-login",
            Map.of("email", email, "displayName", "Quota User"),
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

  private static byte[] zipBytes(Map<String, byte[]> files) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ZipArchiveOutputStream out = new ZipArchiveOutputStream(bytes)) {
      out.setEncoding(StandardCharsets.UTF_8.name());
      for (Map.Entry<String, byte[]> file : files.entrySet()) {
        ZipArchiveEntry entry = new ZipArchiveEntry(file.getKey());
        entry.setUnixMode(0100644);
        out.putArchiveEntry(entry);
        out.write(file.getValue());
        out.closeArchiveEntry();
      }
    }
    return bytes.toByteArray();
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
