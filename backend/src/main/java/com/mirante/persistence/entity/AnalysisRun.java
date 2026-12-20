package com.mirante.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "analysis_run")
public class AnalysisRun {
  @Id
  @Column(name = "id", nullable = false)
  public UUID id;

  @Column(name = "snapshot_id", nullable = false)
  public UUID snapshotId;

  @Column(name = "status", nullable = false, columnDefinition = "text")
  public String status;

  @Column(name = "stage", columnDefinition = "text")
  public String stage;

  @Column(name = "progress", nullable = false)
  public int progress;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "versions", nullable = false, columnDefinition = "jsonb")
  public Map<String, Object> versions = new TreeMap<>();

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "summary", columnDefinition = "jsonb")
  public Map<String, Object> summary;

  @Column(name = "error_code", columnDefinition = "text")
  public String errorCode;

  @Column(name = "error_message", columnDefinition = "text")
  public String errorMessage;

  @Column(name = "created_at", nullable = false)
  public Instant createdAt;

  @Column(name = "started_at")
  public Instant startedAt;

  @Column(name = "finished_at")
  public Instant finishedAt;

  @Column(name = "updated_at", nullable = false)
  public Instant updatedAt;

  @Column(name = "heartbeat_at")
  public Instant heartbeatAt;

  @Column(name = "cancel_requested_at")
  public Instant cancelRequestedAt;

  protected AnalysisRun() {}

  public AnalysisRun(UUID id, UUID snapshotId, Instant createdAt) {
    this.id = id;
    this.snapshotId = snapshotId;
    this.status = "queued";
    this.stage = "queued";
    this.progress = 0;
    this.createdAt = createdAt;
    this.updatedAt = createdAt;
  }
}
