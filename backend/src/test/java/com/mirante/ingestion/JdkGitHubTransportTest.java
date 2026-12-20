package com.mirante.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class JdkGitHubTransportTest {

  @Test
  void doesNotFollowRedirectsAndSendsRequestHeaders() throws Exception {
    AtomicInteger redirectHits = new AtomicInteger();
    AtomicReference<String> accept = new AtomicReference<>();
    AtomicReference<String> userAgent = new AtomicReference<>();
    HttpServer server =
        HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/redirect",
        exchange -> {
          redirectHits.incrementAndGet();
          accept.set(exchange.getRequestHeaders().getFirst("Accept"));
          userAgent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
          exchange.getResponseHeaders().add("Location", "/ok");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    server.createContext(
        "/ok",
        exchange -> {
          byte[] body = "hello".getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, body.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
        });
    server.start();
    try {
      GitHubProperties properties = new GitHubProperties();
      properties.setConnectTimeout(Duration.ofSeconds(1));
      properties.setRequestTimeout(Duration.ofSeconds(2));
      JdkGitHubTransport transport = new JdkGitHubTransport(properties);
      URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());

      try (GitHubResponse redirect =
          transport.get(
              base.resolve("/redirect"),
              Map.of("Accept", "application/test", "User-Agent", "mirante"))) {
        assertThat(redirect.status()).isEqualTo(302);
        assertThat(redirect.header("Location")).isEqualTo("/ok");
        assertThat(redirect.body().readAllBytes()).isEmpty();
      }
      assertThat(redirectHits).hasValue(1);
      assertThat(accept).hasValue("application/test");
      assertThat(userAgent).hasValue("mirante");

      try (GitHubResponse ok =
          transport.get(
              base.resolve("/ok"),
              Map.of("Accept", "application/json", "User-Agent", "mirante"))) {
        assertThat(ok.status()).isEqualTo(200);
        assertThat(new String(ok.body().readAllBytes(), StandardCharsets.UTF_8))
            .isEqualTo("hello");
      }
    } finally {
      server.stop(0);
    }
  }
}
