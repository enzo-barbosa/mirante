package com.mirante.ingestion;

import com.mirante.api.ApiException;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.platform.SubmissionQuotaService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Registra submissão GitHub validada como snapshot pending + run queued, sem rede na API. */
@Service
public class GitHubSubmissionService {

  private final SnapshotRepository snapshots;
  private final AnalysisRunRepository runs;
  private final JdbcClient jdbc;
  private final TransactionTemplate transactions;
  private final IngestionAvailability availability;
  private final SubmissionQuotaService quotas;

  public GitHubSubmissionService(
      SnapshotRepository snapshots,
      AnalysisRunRepository runs,
      JdbcClient jdbc,
      PlatformTransactionManager transactionManager,
      IngestionAvailability availability,
      SubmissionQuotaService quotas) {
    this.snapshots = snapshots;
    this.runs = runs;
    this.jdbc = jdbc;
    this.transactions = new TransactionTemplate(transactionManager);
    this.availability = availability;
    this.quotas = quotas;
  }

  public IngestionDtos.SubmissionView submit(
      UUID ownerId, UUID projectId, String rawUrl) {
    if (!ownsProject(ownerId, projectId)) {
      throw projectNotFound();
    }
    availability.requireEnabled();
    GitHubRepositoryUrl url;
    try {
      url = GitHubRepositoryUrl.parse(rawUrl);
    } catch (IllegalArgumentException e) {
      throw invalidUrl();
    }
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Instant now = Instant.now();
    String normalized = url.normalizedUrl();
    transactions.executeWithoutResult(
        status -> {
          List<UUID> ownedProjects =
              jdbc.sql(
                      """
                      SELECT id FROM project
                      WHERE id = :projectId AND owner_id = :ownerId
                      FOR KEY SHARE
                      """)
                  .param("projectId", projectId)
                  .param("ownerId", ownerId)
                  .query(UUID.class)
                  .list();
          if (ownedProjects.isEmpty()) throw projectNotFound();
          quotas.checkCanSubmit(ownerId, null);
          snapshots.save(
              new Snapshot(
                  snapshotId,
                  projectId,
                  "github",
                  normalized,
                  normalized,
                  null,
                  "pending",
                  "snapshots/" + snapshotId,
                  now,
                  now));
          runs.save(new AnalysisRun(runId, snapshotId, now));
        });
    return new IngestionDtos.SubmissionView(snapshotId, runId, "queued");
  }

  private boolean ownsProject(UUID ownerId, UUID projectId) {
    if (ownerId == null || projectId == null) return false;
    Long count =
        jdbc.sql("SELECT count(*) FROM project WHERE id = :projectId AND owner_id = :ownerId")
            .param("projectId", projectId)
            .param("ownerId", ownerId)
            .query(Long.class)
            .single();
    return count != null && count > 0;
  }

  private static ApiException invalidUrl() {
    return new ApiException(
        HttpStatus.BAD_REQUEST, "INVALID_GITHUB_URL", "URL do GitHub inválida");
  }

  private static ApiException projectNotFound() {
    return new ApiException(
        HttpStatus.NOT_FOUND, "PROJECT_NOT_FOUND", "Projeto não encontrado");
  }
}
