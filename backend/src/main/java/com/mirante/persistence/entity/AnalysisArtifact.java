package com.mirante.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "analysis_artifact")
public class AnalysisArtifact {
  @Id
  @Column(name = "id", nullable = false)
  public UUID id;

  @Column(name = "run_id", nullable = false)
  public UUID runId;

  @Column(name = "kind", nullable = false, columnDefinition = "text")
  public String kind;

  @Column(name = "producer_id", nullable = false, columnDefinition = "text")
  public String producerId;

  @Column(name = "producer_version", nullable = false, columnDefinition = "text")
  public String producerVersion;

  @Column(name = "schema_version", nullable = false, columnDefinition = "text")
  public String schemaVersion;

  @Column(name = "rel_path", nullable = false, columnDefinition = "text")
  public String relPath;

  @Column(name = "sha256", nullable = false, length = 64)
  public String sha256;

  @Column(name = "size_bytes", nullable = false)
  public long sizeBytes;

  @Column(name = "created_at", nullable = false)
  public Instant createdAt;

  protected AnalysisArtifact() {}

  public AnalysisArtifact(
      UUID id,
      UUID runId,
      String kind,
      String producerId,
      String producerVersion,
      String schemaVersion,
      String relPath,
      String sha256,
      long sizeBytes,
      Instant createdAt) {
    this.id = id;
    this.runId = runId;
    this.kind = kind;
    this.producerId = producerId;
    this.producerVersion = producerVersion;
    this.schemaVersion = schemaVersion;
    this.relPath = relPath;
    this.sha256 = sha256;
    this.sizeBytes = sizeBytes;
    this.createdAt = createdAt;
  }
}
