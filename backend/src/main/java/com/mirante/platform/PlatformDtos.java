package com.mirante.platform;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DTOs públicos de contas e projetos da plataforma (F3a), em camelCase. */
public final class PlatformDtos {

  private PlatformDtos() {}

  public record UserView(UUID id, String email, String displayName) {}

  public record LocalLoginRequest(String email, String displayName) {}

  public record CreateProjectRequest(String name) {}

  public record ProjectView(UUID id, String name, Instant createdAt) {}

  public record ProjectList(List<ProjectView> items) {}

  public record RunErrorView(String code, String message) {}

  public record ProjectRunView(
      UUID runId,
      UUID snapshotId,
      String sourceType,
      String sourceRef,
      String snapshotStatus,
      String status,
      String stage,
      int progress,
      RunErrorView error,
      Instant createdAt,
      Instant startedAt,
      Instant finishedAt,
      Instant updatedAt) {}

  public record ProjectDetail(
      UUID id, String name, Instant createdAt, List<ProjectRunView> runs) {}

  public record AccountLimitsView(
      int projects,
      int maxProjects,
      int activeRuns,
      int maxActiveRunsPerUser,
      int queuedRuns,
      int maxQueueSize,
      long storageUsedBytes,
      long maxStorageBytesPerUser) {}
}
