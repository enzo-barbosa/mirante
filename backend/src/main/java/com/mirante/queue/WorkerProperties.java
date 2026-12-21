package com.mirante.queue;

import java.time.Duration;
import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuração do worker único e do subprocesso Java (ADR-0008/0003/0009). */
@ConfigurationProperties(prefix = "app.worker")
public class WorkerProperties {

  private boolean enabled = true;
  private Path javaJar = Path.of("../workers/java/target/mirante-java-worker.jar");
  private Path tsCli = Path.of("../workers/ts/dist/cli.js");
  private String nodeExecutable = "node";
  private int tsMaxOldSpaceSize = 768;
  private Duration timeout = Duration.ofMinutes(5);
  private String maxHeap = "768m";
  private long pollIntervalMs = 1000;
  private long heartbeatIntervalMs = 5000;

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }

  public Path getJavaJar() {
    return javaJar;
  }

  public void setJavaJar(Path javaJar) {
    this.javaJar = javaJar;
  }

  public Path getTsCli() {
    return tsCli;
  }

  public void setTsCli(Path tsCli) {
    this.tsCli = tsCli;
  }

  public String getNodeExecutable() {
    return nodeExecutable;
  }

  public void setNodeExecutable(String nodeExecutable) {
    this.nodeExecutable = nodeExecutable;
  }

  public int getTsMaxOldSpaceSize() {
    return tsMaxOldSpaceSize;
  }

  public void setTsMaxOldSpaceSize(int tsMaxOldSpaceSize) {
    this.tsMaxOldSpaceSize = tsMaxOldSpaceSize;
  }

  public Duration getTimeout() {
    return timeout;
  }

  public void setTimeout(Duration timeout) {
    this.timeout = timeout;
  }

  public String getMaxHeap() {
    return maxHeap;
  }

  public void setMaxHeap(String maxHeap) {
    this.maxHeap = maxHeap;
  }

  public long getPollIntervalMs() {
    return pollIntervalMs;
  }

  public void setPollIntervalMs(long pollIntervalMs) {
    this.pollIntervalMs = pollIntervalMs;
  }

  public long getHeartbeatIntervalMs() {
    return heartbeatIntervalMs;
  }

  public void setHeartbeatIntervalMs(long heartbeatIntervalMs) {
    this.heartbeatIntervalMs = heartbeatIntervalMs;
  }
}
