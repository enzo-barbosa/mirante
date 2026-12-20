package com.mirante.ingestion;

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
import java.util.Map;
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

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"app.ingestion.enabled=false"})
@ActiveProfiles("test")
class IngestionKillSwitchIntegrationTest {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
  }

  @LocalServerPort private int port;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcClient jdbc;
  @Autowired ArtifactStorage storage;

  @BeforeEach
  void clearQueuedRuns() {
    jdbc.sql("DELETE FROM analysis_run WHERE status IN ('queued', 'running')").update();
  }

  @Test
  void disabledIngestionRejectsZipAndGithubAfterAuthAndOwnership() throws Exception {
    TestClient anonymous = new TestClient();
    UUID project = UUID.randomUUID();
    byte[] zip = zipBytes();
    assertError(
        anonymous.uploadZip(project, "a.zip", zip, null, true), 401, "UNAUTHENTICATED");
    assertError(
        anonymous.post(
            "/api/projects/" + project + "/snapshots/github",
            Map.of("url", "https://github.com/octo/Disabled"),
            null),
        401,
        "UNAUTHENTICATED");

    TestClient alice = new TestClient();
    login(alice, "kill-" + UUID.randomUUID() + "@example.com");
    String csrf = csrf(alice);
    UUID projectId = createProject(alice, csrf, "Kill switch");

    assertError(
        alice.uploadZip(projectId, "a.zip", zip, null, true), 403, "CSRF_INVALID");
    assertError(
        alice.uploadZip(projectId, "a.zip", zip, csrf, true),
        503,
        "INGESTION_DISABLED");
    assertError(
        alice.post(
            "/api/projects/" + projectId + "/snapshots/github",
            Map.of("url", "https://github.com/octo/Disabled"),
            csrf),
        503,
        "INGESTION_DISABLED");

    TestClient bob = new TestClient();
    login(bob, "kill-bob-" + UUID.randomUUID() + "@example.com");
    String bobCsrf = csrf(bob);
    assertError(
        bob.uploadZip(projectId, "a.zip", zip, bobCsrf, true),
        404,
        "PROJECT_NOT_FOUND");
    assertError(
        bob.post(
            "/api/projects/" + projectId + "/snapshots/github",
            Map.of("url", "https://github.com/octo/Disabled"),
            bobCsrf),
        404,
        "PROJECT_NOT_FOUND");

    assertThat(
            jdbc.sql("SELECT count(*) FROM snapshot WHERE project_id = :projectId")
                .param("projectId", projectId)
                .query(Long.class)
                .single())
        .isZero();
    assertThat(
            jdbc.sql(
                    """
                    SELECT count(*)
                    FROM analysis_run r
                    JOIN snapshot s ON s.id = r.snapshot_id
                    WHERE s.project_id = :projectId
                    """)
                .param("projectId", projectId)
                .query(Long.class)
                .single())
        .isZero();
  }

  private void login(TestClient client, String email) throws Exception {
    HttpResponse<String> response =
        client.post(
            "/api/auth/local-login",
            Map.of("email", email, "displayName", "Kill User"),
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

  private static byte[] zipBytes() throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ZipArchiveOutputStream out = new ZipArchiveOutputStream(bytes)) {
      out.setEncoding(StandardCharsets.UTF_8.name());
      ZipArchiveEntry entry = new ZipArchiveEntry("pom.xml");
      entry.setUnixMode(0100644);
      out.putArchiveEntry(entry);
      out.write("<project/>".getBytes(StandardCharsets.UTF_8));
      out.closeArchiveEntry();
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
