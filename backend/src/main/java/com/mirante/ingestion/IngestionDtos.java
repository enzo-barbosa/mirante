package com.mirante.ingestion;

import java.util.UUID;

/** DTOs públicos de submissão de snapshot (F3b). */
public final class IngestionDtos {

  private IngestionDtos() {}

  public record SubmissionView(UUID snapshotId, UUID runId, String status) {}

  public record GitHubUrlRequest(String url) {}
}
