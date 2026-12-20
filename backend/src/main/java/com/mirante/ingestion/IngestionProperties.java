package com.mirante.ingestion;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Limites iniciais de ingestão (calibráveis; ADR-0008). */
@ConfigurationProperties(prefix = "app.ingestion.limits")
public class IngestionProperties {

  private long maxZipBytes = 10L * 1024 * 1024;
  private long maxTarballBytes = 20L * 1024 * 1024;
  private long maxExtractedBytes = 50L * 1024 * 1024;
  private int maxFiles = 10_000;
  private long maxFileBytes = 2L * 1024 * 1024;
  private int maxCompressionRatio = 100;

  public long getMaxZipBytes() {
    return maxZipBytes;
  }

  public void setMaxZipBytes(long maxZipBytes) {
    this.maxZipBytes = maxZipBytes;
  }

  public long getMaxExtractedBytes() {
    return maxExtractedBytes;
  }

  public long getMaxTarballBytes() {
    return maxTarballBytes;
  }

  public void setMaxTarballBytes(long maxTarballBytes) {
    this.maxTarballBytes = maxTarballBytes;
  }

  public void setMaxExtractedBytes(long maxExtractedBytes) {
    this.maxExtractedBytes = maxExtractedBytes;
  }

  public int getMaxFiles() {
    return maxFiles;
  }

  public void setMaxFiles(int maxFiles) {
    this.maxFiles = maxFiles;
  }

  public long getMaxFileBytes() {
    return maxFileBytes;
  }

  public void setMaxFileBytes(long maxFileBytes) {
    this.maxFileBytes = maxFileBytes;
  }

  public int getMaxCompressionRatio() {
    return maxCompressionRatio;
  }

  public void setMaxCompressionRatio(int maxCompressionRatio) {
    this.maxCompressionRatio = maxCompressionRatio;
  }
}
