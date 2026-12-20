package com.mirante.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "project")
public class Project {
  @Id
  @Column(name = "id", nullable = false)
  public UUID id;

  @Column(name = "owner_id", nullable = false)
  public UUID ownerId;

  @Column(name = "name", nullable = false, columnDefinition = "text")
  public String name;

  @Column(name = "created_at", nullable = false)
  public Instant createdAt;

  protected Project() {}

  public Project(UUID id, UUID ownerId, String name, Instant createdAt) {
    this.id = id;
    this.ownerId = ownerId;
    this.name = name;
    this.createdAt = createdAt;
  }
}
