package com.mirante.queue;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuração da retenção/limpeza de runs terminais e arquivos órfãos (ADR-0008). */
@ConfigurationProperties(prefix = "app.cleanup")
public class CleanupProperties {

  private boolean enabled = true;
  private long intervalMs = 3_600_000L;
  private Duration failedRunRetention = Duration.ofHours(24);

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }

  public long getIntervalMs() {
    return intervalMs;
  }

  public void setIntervalMs(long intervalMs) {
    this.intervalMs = intervalMs;
  }

  public Duration getFailedRunRetention() {
    return failedRunRetention;
  }

  public void setFailedRunRetention(Duration failedRunRetention) {
    this.failedRunRetention = failedRunRetention;
  }
}
