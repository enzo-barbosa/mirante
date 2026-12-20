package com.mirante.queue;

import com.mirante.persistence.ArtifactStorage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Retenção de 24 h para runs failed/cancelled, snapshots sem outros runs e órfãos do volume. */
@Service
public class RunCleanupService {

  public record CleanupResult(int expiredRuns, int expiredSnapshots, int orphanEntries) {}

  private static final Logger log = LoggerFactory.getLogger(RunCleanupService.class);

  private final JdbcClient jdbc;
  private final TransactionTemplate transactions;
  private final ArtifactStorage storage;
  private final CleanupProperties properties;

  public RunCleanupService(
      JdbcClient jdbc,
      PlatformTransactionManager transactionManager,
      ArtifactStorage storage,
      CleanupProperties properties) {
    if (properties.getFailedRunRetention() == null
        || properties.getFailedRunRetention().isZero()
        || properties.getFailedRunRetention().isNegative()) {
      throw new IllegalArgumentException("app.cleanup.failed-run-retention inválido");
    }
    if (properties.getIntervalMs() <= 0) {
      throw new IllegalArgumentException("app.cleanup.interval-ms inválido");
    }
    this.jdbc = jdbc;
    this.transactions = new TransactionTemplate(transactionManager);
    this.storage = storage;
    this.properties = properties;
  }

  public CleanupResult cleanupExpired(Instant now) {
    if (now == null) throw new IllegalArgumentException("now ausente");
    Instant cutoff = now.minus(properties.getFailedRunRetention());
    Deletion deleted = transactions.execute(status -> deleteExpired(cutoff));
    if (deleted == null) deleted = new Deletion(List.of(), List.of());
    for (UUID runId : deleted.runIds()) {
      cleanup(
          () -> storage.deleteRunDirectory(runId),
          "diretório de artefatos do run expirado");
      cleanup(
          () -> storage.deleteTree(storage.workerTempDirectory(runId)),
          "diretório temporário do run expirado");
    }
    for (UUID snapshotId : deleted.snapshotIds()) {
      cleanup(
          () -> storage.deleteSnapshotDirectory(snapshotId),
          "diretório do snapshot expirado");
      cleanup(
          () -> storage.deleteIngestionStaging(snapshotId),
          "staging do snapshot expirado");
    }
    int orphans = cleanupOrphans(cutoff);
    CleanupResult result =
        new CleanupResult(deleted.runIds().size(), deleted.snapshotIds().size(), orphans);
    if (result.expiredRuns() > 0 || result.expiredSnapshots() > 0 || result.orphanEntries() > 0) {
      log.info(
          "Limpeza periódica: runsExpirados={} snapshotsExpirados={} orfaos={}",
          result.expiredRuns(),
          result.expiredSnapshots(),
          result.orphanEntries());
    }
    return result;
  }

  private Deletion deleteExpired(Instant cutoff) {
    List<ExpiredRun> expired =
        jdbc.sql(
                """
                SELECT id, snapshot_id
                FROM analysis_run
                WHERE status IN ('failed', 'cancelled')
                  AND finished_at IS NOT NULL
                  AND finished_at < :cutoff
                ORDER BY id
                FOR UPDATE SKIP LOCKED
                """)
            .param("cutoff", Timestamp.from(cutoff))
            .query(
                (rs, rowNum) ->
                    new ExpiredRun(
                        rs.getObject("id", UUID.class), rs.getObject("snapshot_id", UUID.class)))
            .list();
    List<UUID> deletedRuns = new ArrayList<>();
    Set<UUID> candidateSnapshots = new LinkedHashSet<>();
    for (ExpiredRun run : expired) {
      int updated =
          jdbc.sql("DELETE FROM analysis_run WHERE id = :id")
              .param("id", run.runId())
              .update();
      if (updated == 1) {
        deletedRuns.add(run.runId());
        candidateSnapshots.add(run.snapshotId());
      }
    }
    List<UUID> deletedSnapshots = new ArrayList<>();
    for (UUID snapshotId : candidateSnapshots) {
      deletedSnapshots.addAll(
          jdbc.sql(
                  """
                  DELETE FROM snapshot s
                  WHERE s.id = :snapshotId
                    AND NOT EXISTS (SELECT 1 FROM analysis_run r WHERE r.snapshot_id = s.id)
                  RETURNING s.id
                  """)
              .param("snapshotId", snapshotId)
              .query(UUID.class)
              .list());
    }
    return new Deletion(List.copyOf(deletedRuns), List.copyOf(deletedSnapshots));
  }

  private int cleanupOrphans(Instant cutoff) {
    Set<UUID> runningRunIds =
        new HashSet<>(
            jdbc.sql("SELECT id FROM analysis_run WHERE status = 'running'")
                .query(UUID.class)
                .list());
    Set<UUID> allRunIds =
        new HashSet<>(
            jdbc.sql("SELECT id FROM analysis_run").query(UUID.class).list());
    Set<UUID> allSnapshotIds =
        new HashSet<>(jdbc.sql("SELECT id FROM snapshot").query(UUID.class).list());
    Set<UUID> activePendingSnapshots =
        new HashSet<>(
            jdbc.sql(
                    """
                    SELECT DISTINCT s.id
                    FROM snapshot s
                    JOIN analysis_run r ON r.snapshot_id = s.id
                    WHERE s.status = 'pending' AND r.status IN ('queued', 'running')
                    """)
                .query(UUID.class)
                .list());
    int deleted = 0;
    deleted +=
        sweepDirectory(
            storage.root().resolve("tmp").resolve("worker"),
            entry -> keepEntry(entry, runningRunIds),
            cutoff);
    deleted +=
        sweepDirectory(
            storage.root().resolve("runs"),
            entry -> keepEntry(entry, allRunIds),
            cutoff);
    deleted +=
        sweepDirectory(
            storage.root().resolve("snapshots"),
            entry -> keepEntry(entry, allSnapshotIds),
            cutoff);
    deleted +=
        sweepDirectory(
            storage.ingestionStagingDirectory(),
            entry -> keepEntry(entry, activePendingSnapshots),
            cutoff);
    return deleted;
  }

  private static boolean keepEntry(Path entry, Set<UUID> keptIds) {
    UUID id = leadingUuid(entry.getFileName().toString());
    return id != null && keptIds.contains(id);
  }

  private int sweepDirectory(Path directory, Predicate<Path> keep, Instant cutoff) {
    if (directory == null || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return 0;
    List<Path> entries;
    try (Stream<Path> stream = Files.list(directory)) {
      entries = stream.toList();
    } catch (IOException e) {
      log.warn("Falha ao listar diretório para limpeza ({})", e.getClass().getSimpleName());
      return 0;
    }
    int deleted = 0;
    for (Path entry : entries) {
      if (keep.test(entry) || !isOlderThan(entry, cutoff)) continue;
      try {
        storage.deleteTree(entry);
        deleted++;
      } catch (RuntimeException e) {
        log.warn("Falha ao remover órfão do volume ({})", e.getClass().getSimpleName());
      }
    }
    return deleted;
  }

  private static boolean isOlderThan(Path entry, Instant cutoff) {
    try {
      return Files.getLastModifiedTime(entry, LinkOption.NOFOLLOW_LINKS)
          .toInstant()
          .isBefore(cutoff);
    } catch (IOException e) {
      return false;
    }
  }

  private static UUID leadingUuid(String name) {
    if (name == null) return null;
    String candidate = name.startsWith(".") ? name.substring(1) : name;
    if (candidate.length() < 36) return null;
    try {
      return UUID.fromString(candidate.substring(0, 36));
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private static void cleanup(Runnable action, String description) {
    try {
      action.run();
    } catch (RuntimeException e) {
      log.warn("Falha ao remover {} ({})", description, e.getClass().getSimpleName());
    }
  }

  private record ExpiredRun(UUID runId, UUID snapshotId) {}

  private record Deletion(List<UUID> runIds, List<UUID> snapshotIds) {}
}
