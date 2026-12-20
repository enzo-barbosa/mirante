package com.mirante.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "snapshot")
public class Snapshot {
  @Id
  @Column(name = "id", nullable = false)
  public UUID id;

  @Column(name = "project_id", nullable = false)
  public UUID projectId;

  @Column(name = "source_type", nullable = false, columnDefinition = "text")
  public String sourceType;

  @Column(name = "source_ref", nullable = false, columnDefinition = "text")
  public String sourceRef;

  @Column(name = "content_ref", nullable = false, columnDefinition = "text")
  public String contentRef;

  @Column(name = "content_hash", nullable = false, columnDefinition = "text")
  public String contentHash;

  @Column(name = "status", nullable = false, columnDefinition = "text")
  public String status;

  @Column(name = "root_path", nullable = false, columnDefinition = "text")
  public String rootPath;

  @Column(name = "created_at", nullable = false)
  public Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  public Instant updatedAt;

  protected Snapshot() {}

  public Snapshot(
      UUID id,
      UUID projectId,
      String sourceType,
      String sourceRef,
      String contentRef,
      String contentHash,
      String status,
      String rootPath,
      Instant createdAt,
      Instant updatedAt) {
    this.id = id;
    this.projectId = projectId;
    this.sourceType = sourceType;
    this.sourceRef = sourceRef;
    this.contentRef = contentRef;
    this.contentHash = contentHash;
    this.status = status;
    this.rootPath = rootPath;
    this.createdAt = createdAt;
    this.updatedAt = updatedAt;
  }
}
