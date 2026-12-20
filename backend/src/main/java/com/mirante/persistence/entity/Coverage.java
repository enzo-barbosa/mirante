package com.mirante.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "coverage")
public class Coverage {
  @Id
  @Column(name = "run_id", nullable = false)
  public UUID runId;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "metrics", nullable = false, columnDefinition = "jsonb")
  public Map<String, Integer> metrics = new TreeMap<>();

  protected Coverage() {}

  public Coverage(UUID runId, Map<String, Integer> metrics) {
    this.runId = runId;
    this.metrics = new TreeMap<>(metrics);
  }
}
