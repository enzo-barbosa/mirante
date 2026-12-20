package com.mirante.ingestion;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Timeouts e limite de redirecionamentos do cliente GitHub (ADR-0009). */
@ConfigurationProperties(prefix = "app.ingestion.github")
public class GitHubProperties {

  private Duration connectTimeout = Duration.ofSeconds(5);
  private Duration requestTimeout = Duration.ofSeconds(30);
  private int maxRedirects = 3;

  public Duration getConnectTimeout() {
    return connectTimeout;
  }

  public void setConnectTimeout(Duration connectTimeout) {
    this.connectTimeout = connectTimeout;
  }

  public Duration getRequestTimeout() {
    return requestTimeout;
  }

  public void setRequestTimeout(Duration requestTimeout) {
    this.requestTimeout = requestTimeout;
  }

  public int getMaxRedirects() {
    return maxRedirects;
  }

  public void setMaxRedirects(int maxRedirects) {
    this.maxRedirects = maxRedirects;
  }
}
