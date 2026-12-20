package com.mirante.platform;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Limites de submissão por usuário e fila global (ADR-0008). */
@ConfigurationProperties(prefix = "app.limits")
public class LimitsProperties {

  private int maxActiveRunsPerUser = 1;
  private int maxQueueSize = 10;
  private long maxStorageBytesPerUser = 250L * 1024 * 1024;

  public int getMaxActiveRunsPerUser() {
    return maxActiveRunsPerUser;
  }

  public void setMaxActiveRunsPerUser(int maxActiveRunsPerUser) {
    this.maxActiveRunsPerUser = maxActiveRunsPerUser;
  }

  public int getMaxQueueSize() {
    return maxQueueSize;
  }

  public void setMaxQueueSize(int maxQueueSize) {
    this.maxQueueSize = maxQueueSize;
  }

  public long getMaxStorageBytesPerUser() {
    return maxStorageBytesPerUser;
  }

  public void setMaxStorageBytesPerUser(long maxStorageBytesPerUser) {
    this.maxStorageBytesPerUser = maxStorageBytesPerUser;
  }
}
