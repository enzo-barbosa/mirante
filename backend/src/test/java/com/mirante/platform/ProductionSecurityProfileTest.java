package com.mirante.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.support.PostgresTestSupport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("prod")
class ProductionSecurityProfileTest {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
    registry.add(
        "spring.security.oauth2.client.registration.google.client-id",
        () -> "test-client-id");
    registry.add(
        "spring.security.oauth2.client.registration.google.client-secret",
        () -> "dummy");
  }

  @LocalServerPort private int port;
  @Autowired ApplicationContext context;
  @Autowired ObjectMapper objectMapper;

  @Test
  void localLoginIsAbsentAndGoogleRedirectAndSecureCookieAreConfigured() throws Exception {
    assertThat(context.getBeansOfType(LocalLoginController.class)).isEmpty();
    assertThat(context.getBeansOfType(LocalLoginService.class)).isEmpty();

    HttpClient client =
        HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    HttpResponse<String> google =
        client.send(
            HttpRequest.newBuilder(
                    URI.create("http://localhost:" + port + "/oauth2/authorization/google"))
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(google.statusCode()).isEqualTo(302);
    String location = google.headers().firstValue("Location").orElse("");
    assertThat(location)
        .startsWith("https://accounts.google.com/o/oauth2/v2/auth")
        .contains("client_id=test-client-id")
        .contains("response_type=code")
        .contains("scope=openid");
    String sessionCookie =
        google.headers().allValues("Set-Cookie").stream()
            .filter(value -> value.startsWith("SESSION="))
            .findFirst()
            .orElse("");
    assertThat(sessionCookie)
        .contains("Secure")
        .contains("HttpOnly")
        .contains("SameSite=Lax");

    HttpResponse<String> localLogin =
        client.send(
            HttpRequest.newBuilder(
                    URI.create("http://localhost:" + port + "/api/auth/local-login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}", StandardCharsets.UTF_8))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(localLogin.statusCode()).isNotEqualTo(200);

    HttpResponse<String> me =
        client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/me"))
                .header("Accept", "application/json")
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(me.statusCode()).isEqualTo(401);
    assertThat(me.headers().firstValue("Content-Type").orElse(""))
        .startsWith("application/json");
    JsonNode error = objectMapper.readTree(me.body()).path("error");
    assertThat(error.path("code").asString()).isEqualTo("UNAUTHENTICATED");
    assertThat(me.body()).doesNotContain("Exception").doesNotContain("stack_trace");
  }
}
