package com.mirante.ingestion;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Kill switch da ingestão (ADR-0008); desligado bloqueia novas submissões ZIP/GitHub. */
@ConfigurationProperties(prefix = "app.ingestion")
public class IngestionSwitchProperties {

  private boolean enabled = true;

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }
}
