package com.mirante.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mirante.ai.AiProviderClient.AiCompletionRequest;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class OpenAiCompatibleClientTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static AiProperties properties(String baseUrl) {
    AiProperties properties = new AiProperties();
    properties.setEnabled(true);
    properties.setBaseUrl(baseUrl);
    properties.setModel("model-x");
    properties.setApiKey("test-key");
    properties.setProviderName("fake-provider");
    properties.setInputUsdPerMillion(new BigDecimal("1"));
    properties.setOutputUsdPerMillion(new BigDecimal("2"));
    properties.setTimeout(Duration.ofSeconds(2));
    return properties;
  }

  private static AiCompletionRequest request() {
    return new AiCompletionRequest(
        "model-x",
        List.of(
            new AiCompletionRequest.Message("system", "system text"),
            new AiCompletionRequest.Message("user", "dados")),
        321);
  }

  @Test
  void sendsOpenAiCompatiblePayloadAndParsesContentAndUsage() throws Exception {
    AtomicReference<String> path = new AtomicReference<>();
    AtomicReference<String> authorization = new AtomicReference<>();
    AtomicReference<String> contentType = new AtomicReference<>();
    AtomicReference<String> requestBody = new AtomicReference<>();
    HttpServer server = server();
    server.createContext(
        "/v1/chat/completions",
        exchange -> {
          path.set(exchange.getRequestURI().getPath());
          authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
          contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
          requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          respond(
              exchange,
              200,
              """
              {"choices":[{"message":{"role":"assistant","content":"{\\"claims\\":[]}"}}],
               "usage":{"prompt_tokens":12,"completion_tokens":3,"total_tokens":15}}
              """);
        });
    server.start();
    try {
      OpenAiCompatibleClient client =
          new OpenAiCompatibleClient(
              properties("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/"),
              MAPPER);
      AiProviderClient.AiCompletion completion = client.complete(request(), Duration.ofSeconds(1));

      assertThat(completion.content()).isEqualTo("{\"claims\":[]}");
      assertThat(completion.promptTokens()).isEqualTo(12);
      assertThat(completion.completionTokens()).isEqualTo(3);
      assertThat(completion.totalTokens()).isEqualTo(15);
      assertThat(path.get()).isEqualTo("/v1/chat/completions");
      assertThat(authorization.get()).isEqualTo("Bearer test-key");
      assertThat(contentType.get()).startsWith("application/json");
      JsonNode body = MAPPER.readTree(requestBody.get());
      assertThat(body.path("model").asString()).isEqualTo("model-x");
      assertThat(body.path("max_tokens").asInt()).isEqualTo(321);
      assertThat(body.path("stream").asBoolean()).isFalse();
      assertThat(body.path("response_format").path("type").asString()).isEqualTo("json_object");
      assertThat(body.path("messages")).hasSize(2);
      assertThat(body.path("messages").get(0).path("role").asString()).isEqualTo("system");
      assertThat(body.path("messages").get(1).path("content").asString()).isEqualTo("dados");
    } finally {
      server.stop(0);
    }
  }

  @Test
  void handlesMissingUsageAndComputesTotalWhenOnlyPartsExist() throws Exception {
    HttpServer server = server();
    AtomicInteger call = new AtomicInteger();
    server.createContext(
        "/chat/completions",
        exchange -> {
          int index = call.getAndIncrement();
          if (index == 0) {
            respond(
                exchange,
                200,
                "{\"choices\":[{\"message\":{\"content\":\"{}\"}}]}");
          } else {
            respond(
                exchange,
                200,
                "{\"choices\":[{\"message\":{\"content\":\"{}\"}}],\"usage\":{\"prompt_tokens\":7,\"completion_tokens\":5}}");
          }
        });
    server.start();
    try {
      OpenAiCompatibleClient client =
          new OpenAiCompatibleClient(properties("http://127.0.0.1:" + server.getAddress().getPort()), MAPPER);
      AiProviderClient.AiCompletion first = client.complete(request(), Duration.ofSeconds(1));
      assertThat(first.promptTokens()).isNull();
      assertThat(first.completionTokens()).isNull();
      assertThat(first.totalTokens()).isNull();
      AiProviderClient.AiCompletion second = client.complete(request(), Duration.ofSeconds(1));
      assertThat(second.promptTokens()).isEqualTo(7);
      assertThat(second.completionTokens()).isEqualTo(5);
      assertThat(second.totalTokens()).isEqualTo(12);
    } finally {
      server.stop(0);
    }
  }

  @Test
  void rejectsHttpErrorsMalformedRedirectsAndBadInputs() throws Exception {
    HttpServer server = server();
    AtomicInteger redirectTargetHits = new AtomicInteger();
    server.createContext("/error/chat/completions", exchange -> respond(exchange, 500, "boom"));
    server.createContext(
        "/redirect/chat/completions",
        exchange -> {
          exchange.getResponseHeaders().add("Location", "/target");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    server.createContext(
        "/target",
        exchange -> {
          redirectTargetHits.incrementAndGet();
          respond(exchange, 200, "{\"choices\":[{\"message\":{\"content\":\"{}\"}}]}");
        });
    server.createContext("/malformed/chat/completions", exchange -> respond(exchange, 200, "not-json"));
    server.createContext(
        "/empty-choices/chat/completions", exchange -> respond(exchange, 200, "{\"choices\":[]}"));
    server.createContext(
        "/blank-content/chat/completions",
        exchange -> respond(exchange, 200, "{\"choices\":[{\"message\":{\"content\":\" \"}}]}"));
    server.createContext(
        "/bad-utf8/chat/completions",
        exchange -> {
          byte[] bytes = new byte[] {(byte) 0xC3, 0x28};
          exchange.sendResponseHeaders(200, bytes.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
          }
        });
    server.createContext(
        "/too-big/chat/completions",
        exchange -> {
          byte[] bytes = new byte[OpenAiCompatibleClient.MAX_RESPONSE_BYTES + 1];
          java.util.Arrays.fill(bytes, (byte) 'x');
          exchange.sendResponseHeaders(200, bytes.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
          }
        });
    server.createContext(
        "/slow/chat/completions",
        exchange -> {
          try {
            Thread.sleep(400);
          } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
          }
          respond(exchange, 200, "{\"choices\":[{\"message\":{\"content\":\"{}\"}}]}");
        });
    server.createContext(
        "/long-usage/chat/completions",
        exchange ->
            respond(
                exchange,
                200,
                "{\"choices\":[{\"message\":{\"content\":\"{}\"}}],\"usage\":{\"prompt_tokens\":2147483647,\"completion_tokens\":2147483647}}"));
    server.start();
    try {
      String base = "http://127.0.0.1:" + server.getAddress().getPort();
      assertProviderFails(() -> clientFor(base, "/error").complete(request(), Duration.ofSeconds(1)));
      assertProviderFails(() -> clientFor(base, "/redirect").complete(request(), Duration.ofSeconds(1)));
      assertThat(redirectTargetHits).hasValue(0);
      assertProviderFails(() -> clientFor(base, "/malformed").complete(request(), Duration.ofSeconds(1)));
      assertProviderFails(() -> clientFor(base, "/empty-choices").complete(request(), Duration.ofSeconds(1)));
      assertProviderFails(() -> clientFor(base, "/blank-content").complete(request(), Duration.ofSeconds(1)));
      assertProviderFails(() -> clientFor(base, "/bad-utf8").complete(request(), Duration.ofSeconds(1)));
      assertProviderFails(() -> clientFor(base, "/too-big").complete(request(), Duration.ofSeconds(1)));
      assertProviderFails(
          () -> clientFor(base, "/slow").complete(request(), Duration.ofMillis(80)));
      AiProviderClient.AiCompletion saturated =
          clientFor(base, "/long-usage").complete(request(), Duration.ofSeconds(1));
      assertThat(saturated.totalTokens()).isEqualTo(Integer.MAX_VALUE);

      OpenAiCompatibleClient client = clientFor(base, "/error");
      assertThatThrownBy(() -> client.complete(request(), Duration.ZERO))
          .isInstanceOf(AiProviderException.class);
      assertThatThrownBy(() -> client.complete(null, Duration.ofSeconds(1)))
          .isInstanceOf(AiProviderException.class);
      assertThatThrownBy(
              () -> client.complete(new AiCompletionRequest("m", List.of(), 10), Duration.ofSeconds(1)))
          .isInstanceOf(AiProviderException.class);

      AiProperties disabled = new AiProperties();
      OpenAiCompatibleClient unconfigured = new OpenAiCompatibleClient(disabled, MAPPER);
      assertThatThrownBy(() -> unconfigured.complete(request(), Duration.ofSeconds(1)))
          .isInstanceOf(AiProviderException.class);
    } finally {
      server.stop(0);
    }
  }

  private static OpenAiCompatibleClient clientFor(String base, String prefix) {
    return new OpenAiCompatibleClient(properties(base + prefix), MAPPER);
  }

  private interface Call {
    void run() throws Exception;
  }

  private static void assertProviderFails(Call call) {
    assertThatThrownBy(call::run)
        .isInstanceOf(AiProviderException.class)
        .hasMessageNotContaining("test-key")
        .hasMessageNotContaining("boom");
  }

  @Test
  void exceptionMessagesDoNotContainSecretOrPayload() throws Exception {
    HttpServer server = server();
    server.createContext("/chat/completions", exchange -> respond(exchange, 401, "{\"error\":\"secret-body\"}"));
    server.start();
    try {
      OpenAiCompatibleClient client =
          new OpenAiCompatibleClient(
              properties("http://127.0.0.1:" + server.getAddress().getPort()), MAPPER);
      assertThatThrownBy(() -> client.complete(request(), Duration.ofSeconds(1)))
          .isInstanceOf(AiProviderException.class)
          .hasMessageNotContaining("test-key")
          .hasMessageNotContaining("secret-body")
          .hasMessageNotContaining("dados");
    } finally {
      server.stop(0);
    }
  }

  private static HttpServer server() throws IOException {
    return HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
  }

  private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
      throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream out = exchange.getResponseBody()) {
      out.write(bytes);
    }
  }
}
