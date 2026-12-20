package com.mirante.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.entity.AppUser;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.AppUserRepository;
import com.mirante.persistence.repository.ProjectRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.support.PostgresTestSupport;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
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
class PlatformIntegrationTest {

  private static final List<String> RUN_SUFFIXES =
      List.of(
          "",
          "/overview",
          "/module-map?key=module",
          "/node?key=key",
          "/neighbors?key=key",
          "/flows",
          "/flows/detail?key=flow",
          "/search?q=place",
          "/evidence/ev-x/snippet",
          "/findings");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
  }

  @LocalServerPort private int port;

  @Autowired JdbcClient jdbc;
  @Autowired ObjectMapper objectMapper;
  @Autowired AppUserRepository users;
  @Autowired ProjectRepository projects;
  @Autowired SnapshotRepository snapshots;
  @Autowired AnalysisRunRepository runs;
  @Autowired ArtifactStorage storage;
  @Autowired AccountService accounts;

  @Test
  void localLoginCreatesPersistedSessionAndCsrfProtectsMutations() throws Exception {
    TestClient client = new TestClient();
    String email = "Alice-" + UUID.randomUUID() + "@Example.com";
    String normalizedEmail = email.toLowerCase(Locale.ROOT);
    String sub = "local:" + normalizedEmail;

    HttpResponse<String> login =
        client.post(
            "/api/auth/local-login", Map.of("email", email, "displayName", "Alice"), null);
    assertThat(login.statusCode()).isEqualTo(200);
    String sessionCookie = cookieHeader(login, "SESSION=");
    assertThat(sessionCookie)
        .contains("HttpOnly")
        .contains("SameSite=Lax")
        .doesNotContain("Secure");
    JsonNode user = json(login);
    UUID userId = UUID.fromString(user.path("id").asString());
    assertThat(user.path("email").asString()).isEqualTo(normalizedEmail);
    assertThat(user.path("displayName").asString()).isEqualTo("Alice");
    assertThat(
            jdbc.sql("SELECT count(*) FROM app_user WHERE google_sub = :sub")
                .param("sub", sub)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT count(*) FROM spring_session WHERE principal_name = :sub")
                .param("sub", sub)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    """
                    SELECT count(*)
                    FROM spring_session_attributes a
                    JOIN spring_session s ON s.primary_id = a.session_primary_id
                    WHERE s.principal_name = :sub
                    """)
                .param("sub", sub)
                .query(Long.class)
                .single())
        .isGreaterThan(0);

    HttpResponse<String> secondLogin =
        client.post(
            "/api/auth/local-login",
            Map.of("email", normalizedEmail, "displayName", "Alice Updated"),
            null);
    assertThat(secondLogin.statusCode()).isEqualTo(200);
    JsonNode updated = json(secondLogin);
    assertThat(updated.path("id").asString()).isEqualTo(userId.toString());
    assertThat(updated.path("displayName").asString()).isEqualTo("Alice Updated");
    assertThat(
            jdbc.sql("SELECT display_name FROM app_user WHERE id = :id")
                .param("id", userId)
                .query(String.class)
                .single())
        .isEqualTo("Alice Updated");
    assertThat(
            jdbc.sql("SELECT count(*) FROM app_user WHERE google_sub = :sub")
                .param("sub", sub)
                .query(Long.class)
                .single())
        .isEqualTo(1);

    HttpResponse<String> me = client.get("/api/auth/me");
    assertThat(me.statusCode()).isEqualTo(200);
    assertThat(json(me).path("id").asString()).isEqualTo(userId.toString());
    String csrfCookieHeader = cookieHeader(me, "XSRF-TOKEN=");
    assertThat(csrfCookieHeader)
        .contains("SameSite=Lax")
        .doesNotContain("HttpOnly")
        .doesNotContain("Secure");
    String csrf = client.cookie("XSRF-TOKEN");
    assertThat(csrf).isNotBlank();

    HttpResponse<String> initialList = client.get("/api/projects");
    assertThat(initialList.statusCode()).isEqualTo(200);
    assertThat(json(initialList).path("items")).isEmpty();

    assertError(
        client.post("/api/projects", Map.of("name", "Sem CSRF"), null),
        403,
        "CSRF_INVALID");
    assertError(
        client.post("/api/projects", Map.of("name", "CSRF Errado"), "wrong"),
        403,
        "CSRF_INVALID");
    HttpResponse<String> created =
        client.post("/api/projects", Map.of("name", "  Meu Projeto  "), csrf);
    assertThat(created.statusCode()).isEqualTo(201);
    JsonNode project = json(created);
    assertThat(project.path("name").asString()).isEqualTo("Meu Projeto");
    assertThat(project.path("id").asString()).isNotBlank();
    Instant.parse(project.path("createdAt").asString());

    assertError(client.post("/api/auth/logout", null, null), 403, "CSRF_INVALID");
    HttpResponse<String> getLogout = client.get("/api/auth/logout");
    assertThat(getLogout.statusCode()).isNotEqualTo(204);
    assertThat(client.get("/api/auth/me").statusCode()).isEqualTo(200);

    HttpResponse<String> logout = client.post("/api/auth/logout", null, csrf);
    assertThat(logout.statusCode()).isEqualTo(204);
    assertError(client.get("/api/auth/me"), 401, "UNAUTHENTICATED");
    assertThat(
            jdbc.sql("SELECT count(*) FROM spring_session WHERE principal_name = :sub")
                .param("sub", sub)
                .query(Long.class)
                .single())
        .isZero();

    assertError(
        new TestClient()
            .post(
                "/api/auth/local-login",
                Map.of("email", "not-an-email", "displayName", "X"),
                null),
        400,
        "INVALID_PARAMETER");
    assertError(
        new TestClient()
            .post(
                "/api/auth/local-login",
                Map.of("email", "ok@example.com", "displayName", "x".repeat(201)),
                null),
        400,
        "INVALID_PARAMETER");
  }

  @Test
  void projectsValidateLimitIsolateAndDeleteCascadeWithVolumeCleanup() throws Exception {
    TestClient alice = new TestClient();
    String aliceEmail = "alice-" + UUID.randomUUID() + "@example.com";
    login(alice, aliceEmail, "Alice");
    String csrf = csrf(alice);

    List<UUID> aliceProjects = new ArrayList<>();
    for (int i = 1; i <= 5; i++) {
      UUID id = createProject(alice, csrf, "Projeto " + i);
      aliceProjects.add(id);
    }
    JsonNode list = json(alice.get("/api/projects"));
    assertThat(list.path("items")).hasSize(5);
    assertThat(list.path("items").get(0).path("name").asString()).isEqualTo("Projeto 1");
    assertError(
        alice.post("/api/projects", Map.of("name", "Sexto"), csrf),
        409,
        "PROJECT_LIMIT_REACHED");
    assertError(
        alice.post("/api/projects", Map.of("name", "   "), csrf),
        400,
        "INVALID_PARAMETER");
    assertError(
        alice.post("/api/projects", Map.of("name", "x".repeat(81)), csrf),
        400,
        "INVALID_PARAMETER");
    assertError(
        alice.postRaw("/api/projects", "{\"name\":", csrf), 400, "INVALID_PARAMETER");
    assertError(
        alice.delete("/api/projects/" + UUID.randomUUID(), csrf),
        404,
        "PROJECT_NOT_FOUND");
    assertError(
        alice.delete("/api/projects/not-a-uuid", csrf), 400, "INVALID_PARAMETER");

    TestClient bob = new TestClient();
    login(bob, "bob-" + UUID.randomUUID() + "@example.com", "Bob");
    String bobCsrf = csrf(bob);
    assertThat(json(bob.get("/api/projects")).path("items")).isEmpty();
    UUID targetProject = aliceProjects.get(0);
    assertError(
        bob.delete("/api/projects/" + targetProject, bobCsrf),
        404,
        "PROJECT_NOT_FOUND");
    assertThat(projects.findById(targetProject)).isPresent();

    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Instant now = Instant.now();
    snapshots.save(
        new Snapshot(
            snapshotId,
            targetProject,
            "zip",
            "fixture",
            "content",
            "hash",
            "ready",
            "snapshots/" + snapshotId,
            now,
            now));
    runs.save(new AnalysisRun(runId, snapshotId, now));
    Path snapshotDir = storage.root().resolve("snapshots").resolve(snapshotId.toString());
    Path runDir = storage.root().resolve("runs").resolve(runId.toString());
    Files.createDirectories(snapshotDir);
    Files.createDirectories(runDir);
    Files.writeString(snapshotDir.resolve("file.txt"), "dado");
    Files.writeString(runDir.resolve("artifact.json"), "{}");

    HttpResponse<String> deleted =
        alice.delete("/api/projects/" + targetProject, csrf);
    assertThat(deleted.statusCode()).isEqualTo(204);
    assertThat(projects.findById(targetProject)).isEmpty();
    assertThat(snapshots.findById(snapshotId)).isEmpty();
    assertThat(runs.findById(runId)).isEmpty();
    assertThat(snapshotDir).doesNotExist();
    assertThat(runDir).doesNotExist();
    assertError(
        alice.delete("/api/projects/" + targetProject, csrf),
        404,
        "PROJECT_NOT_FOUND");

    assertThat(createProject(alice, csrf, "Projeto 6")).isNotNull();
  }

  @Test
  void runEndpointsRequireAuthenticationAndOwnershipBeforeStatus() throws Exception {
    TestClient anonymous = new TestClient();
    UUID absentRun = UUID.randomUUID();
    for (String suffix : RUN_SUFFIXES) {
      assertError(
          anonymous.get("/api/runs/" + absentRun + suffix), 401, "UNAUTHENTICATED");
    }
    assertError(
        anonymous.get("/api/runs/" + absentRun + "/status"), 401, "UNAUTHENTICATED");
    assertError(anonymous.get("/api/auth/me"), 401, "UNAUTHENTICATED");
    assertError(anonymous.get("/api/projects"), 401, "UNAUTHENTICATED");
    assertThat(anonymous.get("/actuator/health").statusCode()).isEqualTo(200);

    TestClient alice = new TestClient();
    JsonNode aliceUser = login(alice, "alice-" + UUID.randomUUID() + "@example.com", "Alice");
    String aliceCsrf = csrf(alice);
    UUID projectId = createProject(alice, aliceCsrf, "Projetos da Alice");
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Instant now = Instant.now();
    snapshots.save(
        new Snapshot(
            snapshotId,
            projectId,
            "zip",
            "fixture",
            "content",
            "hash",
            "ready",
            "snapshots/" + snapshotId,
            now,
            now));
    runs.save(new AnalysisRun(runId, snapshotId, now));
    assertThat(UUID.fromString(aliceUser.path("id").asString())).isNotNull();

    for (String suffix : RUN_SUFFIXES) {
      assertError(alice.get("/api/runs/" + runId + suffix), 409, "RUN_NOT_SUCCEEDED");
    }
    HttpResponse<String> status = alice.get("/api/runs/" + runId + "/status");
    assertThat(status.statusCode()).isEqualTo(200);
    JsonNode statusBody = json(status);
    assertThat(statusBody.path("runId").asString()).isEqualTo(runId.toString());
    assertThat(statusBody.path("status").asString()).isEqualTo("queued");
    assertThat(statusBody.path("stage").asString()).isEqualTo("queued");
    assertThat(statusBody.path("progress").asInt()).isZero();
    assertThat(statusBody.path("error").isNull()).isTrue();
    assertThat(statusBody.path("createdAt").asString()).isNotBlank();
    assertThat(statusBody.path("startedAt").isNull()).isTrue();
    assertThat(statusBody.path("finishedAt").isNull()).isTrue();
    assertError(
        alice.get("/api/runs/" + UUID.randomUUID() + "/status"), 404, "RUN_NOT_FOUND");

    TestClient bob = new TestClient();
    login(bob, "bob-" + UUID.randomUUID() + "@example.com", "Bob");
    for (String suffix : RUN_SUFFIXES) {
      assertError(bob.get("/api/runs/" + runId + suffix), 404, "RUN_NOT_FOUND");
    }
    assertError(
        bob.get("/api/runs/" + runId + "/status"), 404, "RUN_NOT_FOUND");
    assertThat(json(bob.get("/api/projects")).path("items")).isEmpty();
    assertError(
        bob.delete("/api/projects/" + projectId, csrf(bob)),
        404,
        "PROJECT_NOT_FOUND");
  }

  @Test
  void projectDetailListsRunsAndAccountLimitsAreOwnerScoped() throws Exception {
    TestClient anonymous = new TestClient();
    assertError(
        anonymous.get("/api/projects/" + UUID.randomUUID()), 401, "UNAUTHENTICATED");
    assertError(anonymous.get("/api/account/limits"), 401, "UNAUTHENTICATED");

    TestClient alice = new TestClient();
    login(alice, "f4a-" + UUID.randomUUID() + "@example.com", "Alice");
    String aliceCsrf = csrf(alice);
    UUID projectId = createProject(alice, aliceCsrf, "Projeto F4a");
    Instant now = Instant.now();

    UUID oldSnapshotId = UUID.randomUUID();
    snapshots.save(
        new Snapshot(
            oldSnapshotId,
            projectId,
            "zip",
            "old.zip",
            "zip:old",
            "old",
            "ready",
            "snapshots/" + oldSnapshotId,
            now.minusSeconds(60),
            now.minusSeconds(60)));
    UUID oldRunId = UUID.randomUUID();
    AnalysisRun oldRun = new AnalysisRun(oldRunId, oldSnapshotId, now.minusSeconds(60));
    oldRun.status = "succeeded";
    oldRun.stage = "published";
    oldRun.progress = 100;
    oldRun.startedAt = now.minusSeconds(59);
    oldRun.finishedAt = now.minusSeconds(50);
    runs.save(oldRun);

    UUID failedSnapshotId = UUID.randomUUID();
    snapshots.save(
        new Snapshot(
            failedSnapshotId,
            projectId,
            "github",
            "https://github.com/octo/Broken",
            "https://github.com/octo/Broken",
            null,
            "failed",
            "snapshots/" + failedSnapshotId,
            now.minusSeconds(30),
            now.minusSeconds(30)));
    UUID failedRunId = UUID.randomUUID();
    AnalysisRun failedRun = new AnalysisRun(failedRunId, failedSnapshotId, now.minusSeconds(30));
    failedRun.status = "failed";
    failedRun.stage = "failed";
    failedRun.progress = 10;
    failedRun.errorCode = "REPOSITORY_NOT_FOUND";
    failedRun.errorMessage = "Repositório não encontrado";
    failedRun.finishedAt = now.minusSeconds(25);
    runs.save(failedRun);

    UUID activeSnapshotId = UUID.randomUUID();
    snapshots.save(
        new Snapshot(
            activeSnapshotId,
            projectId,
            "zip",
            "active.zip",
            "zip:active",
            "active",
            "pending",
            "snapshots/" + activeSnapshotId,
            now,
            now));
    UUID activeRunId = UUID.randomUUID();
    AnalysisRun activeRun = new AnalysisRun(activeRunId, activeSnapshotId, now);
    activeRun.status = "running";
    activeRun.stage = "parsing";
    activeRun.progress = 30;
    activeRun.startedAt = now;
    runs.save(activeRun);

    HttpResponse<String> detail = alice.get("/api/projects/" + projectId);
    assertThat(detail.statusCode()).isEqualTo(200);
    JsonNode body = json(detail);
    assertThat(body.path("id").asString()).isEqualTo(projectId.toString());
    assertThat(body.path("name").asString()).isEqualTo("Projeto F4a");
    assertThat(body.path("createdAt").asString()).isNotBlank();
    assertThat(body.path("runs")).hasSize(3);
    JsonNode newest = body.path("runs").get(0);
    assertThat(newest.path("runId").asString()).isEqualTo(activeRunId.toString());
    assertThat(newest.path("snapshotId").asString()).isEqualTo(activeSnapshotId.toString());
    assertThat(newest.path("sourceType").asString()).isEqualTo("zip");
    assertThat(newest.path("sourceRef").asString()).isEqualTo("active.zip");
    assertThat(newest.path("snapshotStatus").asString()).isEqualTo("pending");
    assertThat(newest.path("status").asString()).isEqualTo("running");
    assertThat(newest.path("stage").asString()).isEqualTo("parsing");
    assertThat(newest.path("progress").asInt()).isEqualTo(30);
    assertThat(newest.path("error").isNull()).isTrue();
    assertThat(newest.path("startedAt").asString()).isNotBlank();
    JsonNode failed = body.path("runs").get(1);
    assertThat(failed.path("runId").asString()).isEqualTo(failedRunId.toString());
    assertThat(failed.path("sourceType").asString()).isEqualTo("github");
    assertThat(failed.path("sourceRef").asString()).isEqualTo("https://github.com/octo/Broken");
    assertThat(failed.path("error").path("code").asString())
        .isEqualTo("REPOSITORY_NOT_FOUND");
    assertThat(failed.path("error").path("message").asString()).isNotBlank();
    JsonNode oldest = body.path("runs").get(2);
    assertThat(oldest.path("runId").asString()).isEqualTo(oldRunId.toString());
    assertThat(oldest.path("status").asString()).isEqualTo("succeeded");
    assertThat(oldest.path("progress").asInt()).isEqualTo(100);

    Long expectedQueue =
        jdbc.sql("SELECT count(*) FROM analysis_run WHERE status = 'queued'")
            .query(Long.class)
            .single();
    HttpResponse<String> limits = alice.get("/api/account/limits");
    assertThat(limits.statusCode()).isEqualTo(200);
    JsonNode limitsBody = json(limits);
    assertThat(limitsBody.path("projects").asInt()).isEqualTo(1);
    assertThat(limitsBody.path("maxProjects").asInt()).isEqualTo(5);
    assertThat(limitsBody.path("activeRuns").asInt()).isEqualTo(1);
    assertThat(limitsBody.path("maxActiveRunsPerUser").asInt()).isEqualTo(1);
    assertThat(limitsBody.path("queuedRuns").asInt()).isEqualTo(expectedQueue.intValue());
    assertThat(limitsBody.path("maxQueueSize").asInt()).isEqualTo(10);
    assertThat(limitsBody.path("storageUsedBytes").asLong()).isZero();
    assertThat(limitsBody.path("maxStorageBytesPerUser").asLong()).isEqualTo(262144000L);

    TestClient bob = new TestClient();
    login(bob, "f4a-bob-" + UUID.randomUUID() + "@example.com", "Bob");
    assertError(bob.get("/api/projects/" + projectId), 404, "PROJECT_NOT_FOUND");
    assertError(
        bob.get("/api/projects/" + UUID.randomUUID()), 404, "PROJECT_NOT_FOUND");
    JsonNode bobLimits = json(bob.get("/api/account/limits"));
    assertThat(bobLimits.path("projects").asInt()).isZero();
    assertThat(bobLimits.path("activeRuns").asInt()).isZero();
  }

  @Test
  void googleAccountUpsertUsesSubAndUpdatesProfile() {
    String suffix = UUID.randomUUID().toString();
    String sub = "google-" + suffix;
    String initialEmail = "Google-" + suffix + "@Example.com";
    AppUser first = accounts.upsertGoogleUser(sub, initialEmail, "Google One");
    assertThat(first.id).isNotNull();
    assertThat(first.googleSub).isEqualTo(sub);
    assertThat(first.email).isEqualTo(initialEmail.toLowerCase(Locale.ROOT));
    assertThat(first.displayName).isEqualTo("Google One");

    AppUser withoutName =
        accounts.upsertGoogleUser(sub, "renamed-" + suffix + "@example.com", null);
    assertThat(withoutName.id).isEqualTo(first.id);
    assertThat(withoutName.email).isEqualTo("renamed-" + suffix + "@example.com");
    assertThat(withoutName.displayName).isEqualTo("Google One");

    AppUser renamed =
        accounts.upsertGoogleUser(sub, "final-" + suffix + "@example.com", "Google Two");
    assertThat(renamed.id).isEqualTo(first.id);
    assertThat(renamed.email).isEqualTo("final-" + suffix + "@example.com");
    assertThat(renamed.displayName).isEqualTo("Google Two");
    assertThat(accounts.upsertGoogleUser(sub, "final-" + suffix + "@example.com", null).id)
        .isEqualTo(first.id);
    assertThat(users.findByGoogleSub(sub)).isPresent();
    assertThat(
            jdbc.sql("SELECT count(*) FROM app_user WHERE google_sub = :sub")
                .param("sub", sub)
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  private JsonNode login(TestClient client, String email, String displayName)
      throws Exception {
    HttpResponse<String> response =
        client.post(
            "/api/auth/local-login",
            Map.of("email", email, "displayName", displayName),
            null);
    assertThat(response.statusCode()).isEqualTo(200);
    return json(response);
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
    UUID id = UUID.fromString(json(response).path("id").asString());
    assertThat(projects.findById(id)).isPresent();
    return id;
  }

  private JsonNode json(HttpResponse<String> response) throws Exception {
    return objectMapper.readTree(response.body());
  }

  private static String cookieHeader(HttpResponse<String> response, String prefix) {
    return response.headers().allValues("Set-Cookie").stream()
        .filter(value -> value.startsWith(prefix))
        .findFirst()
        .orElseThrow(() -> new AssertionError("Cookie ausente: " + prefix));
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
        .doesNotContain("SECRET");
  }

  private final class TestClient {

    private final CookieManager cookies = new CookieManager();
    private final HttpClient http;

    private TestClient() {
      cookies.setCookiePolicy(CookiePolicy.ACCEPT_ALL);
      http = HttpClient.newBuilder().cookieHandler(cookies).build();
    }

    HttpResponse<String> get(String path) throws Exception {
      return send("GET", path, null, null);
    }

    HttpResponse<String> post(String path, Object body, String csrf) throws Exception {
      String jsonBody = body == null ? null : objectMapper.writeValueAsString(body);
      return send("POST", path, jsonBody, csrf);
    }

    HttpResponse<String> postRaw(String path, String body, String csrf) throws Exception {
      return send("POST", path, body, csrf);
    }

    HttpResponse<String> delete(String path, String csrf) throws Exception {
      return send("DELETE", path, null, csrf);
    }

    String cookie(String name) {
      return cookies.getCookieStore().getCookies().stream()
          .filter(cookie -> cookie.getName().equals(name))
          .map(java.net.HttpCookie::getValue)
          .findFirst()
          .orElse(null);
    }

    private HttpResponse<String> send(
        String method, String path, String body, String csrf) throws Exception {
      HttpRequest.Builder builder =
          HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
              .header("Accept", "application/json");
      if (csrf != null) builder.header("X-XSRF-TOKEN", csrf);
      if (body != null) {
        builder.header("Content-Type", "application/json");
        builder.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
      } else {
        builder.method(method, HttpRequest.BodyPublishers.noBody());
      }
      return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
  }
}
