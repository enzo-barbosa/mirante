package com.mirante.ingestion;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Implementação real com Java 21 HttpClient: sem redirects automáticos e com timeouts. */
@Component
public class JdkGitHubTransport implements GitHubTransport {

  private final HttpClient client;
  private final Duration requestTimeout;

  public JdkGitHubTransport(GitHubProperties properties) {
    this.client =
        HttpClient.newBuilder()
            .connectTimeout(properties.getConnectTimeout())
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    this.requestTimeout = properties.getRequestTimeout();
  }

  @Override
  public GitHubResponse get(URI uri, Map<String, String> headers) throws IOException {
    HttpRequest.Builder builder =
        HttpRequest.newBuilder(uri).timeout(requestTimeout).GET();
    if (headers != null) {
      for (Map.Entry<String, String> header : headers.entrySet()) {
        if (header.getKey() != null && header.getValue() != null) {
          builder.header(header.getKey(), header.getValue());
        }
      }
    }
    try {
      HttpResponse<InputStream> response =
          client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
      return new GitHubResponse(
          response.statusCode(), response.headers().map(), response.body());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("Requisição interrompida", e);
    }
  }
}
