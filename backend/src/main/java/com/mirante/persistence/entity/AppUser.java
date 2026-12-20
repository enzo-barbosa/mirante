package com.mirante.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "app_user")
public class AppUser {
  @Id
  @Column(name = "id", nullable = false)
  public UUID id;

  @Column(name = "email", nullable = false)
  public String email;

  @Column(name = "display_name", columnDefinition = "text")
  public String displayName;

  @Column(name = "google_sub", unique = true, columnDefinition = "text")
  public String googleSub;

  @Column(name = "created_at", nullable = false)
  public Instant createdAt;

  protected AppUser() {}

  public AppUser(UUID id, String email, String displayName, Instant createdAt) {
    this(id, email, displayName, null, createdAt);
  }

  public AppUser(
      UUID id, String email, String displayName, String googleSub, Instant createdAt) {
    this.id = id;
    this.email = email;
    this.displayName = displayName;
    this.googleSub = googleSub;
    this.createdAt = createdAt;
  }
}
