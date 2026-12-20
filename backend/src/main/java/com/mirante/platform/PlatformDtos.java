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
}
