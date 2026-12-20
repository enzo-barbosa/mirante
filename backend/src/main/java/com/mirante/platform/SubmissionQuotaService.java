package com.mirante.platform;

import com.mirante.api.ApiException;
import com.mirante.persistence.ArtifactStorage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Checa quota de runs ativos do dono, fila global e armazenamento antes de criar snapshot/run. Deve
 * ser chamado dentro da transação de submissão (o advisory lock serializa as checagens).
 */
@Service
public class SubmissionQuotaService {

  private final JdbcClient jdbc;
  private final ArtifactStorage storage;
  private final LimitsProperties properties;

  public SubmissionQuotaService(
      JdbcClient jdbc, ArtifactStorage storage, LimitsProperties properties) {
    if (properties.getMaxActiveRunsPerUser() <= 0) {
      throw new IllegalArgumentException("app.limits.max-active-runs-per-user inválido");
    }
    if (properties.getMaxQueueSize() <= 0) {
      throw new IllegalArgumentException("app.limits.max-queue-size inválido");
    }
    if (properties.getMaxStorageBytesPerUser() <= 0) {
      throw new IllegalArgumentException("app.limits.max-storage-bytes-per-user inválido");
    }
    this.jdbc = jdbc;
    this.storage = storage;
    this.properties = properties;
  }

  /**
   * @param incomingBytes tamanho do upload ZIP que será adicionado (ou {@code null} para GitHub,
   *     onde só o uso atual é conhecido antes do aceite).
   */
  public void checkCanSubmit(UUID ownerId, Long incomingBytes) {
    if (ownerId == null) {
      throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Autenticação obrigatória");
    }
    acquireSubmissionLock();
    Long active =
        jdbc.sql(
                """
                SELECT count(*)
                FROM analysis_run r
                JOIN snapshot s ON s.id = r.snapshot_id
                JOIN project p ON p.id = s.project_id
                WHERE p.owner_id = :ownerId AND r.status IN ('queued', 'running')
                """)
            .param("ownerId", ownerId)
            .query(Long.class)
            .single();
    if (active != null && active >= properties.getMaxActiveRunsPerUser()) {
      throw new ApiException(
          HttpStatus.CONFLICT, "ACTIVE_RUN_LIMIT_REACHED", "Limite de análises ativas atingido");
    }
    Long queued =
        jdbc.sql("SELECT count(*) FROM analysis_run WHERE status = 'queued'")
            .query(Long.class)
            .single();
    if (queued != null && queued >= properties.getMaxQueueSize()) {
      throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "QUEUE_FULL", "Fila de análises cheia");
    }
    long used = usageBytes(ownerId);
    long max = properties.getMaxStorageBytesPerUser();
    boolean exceeds =
        incomingBytes == null
            ? used >= max
            : incomingBytes > max || used > max - incomingBytes;
    if (exceeds) {
      throw new ApiException(
          HttpStatus.CONFLICT, "STORAGE_LIMIT_REACHED", "Limite de armazenamento atingido");
    }
  }

  private void acquireSubmissionLock() {
    jdbc.sql("SELECT pg_advisory_xact_lock(742001001)")
        .query((rs, rowNum) -> Boolean.TRUE)
        .list();
  }

  public long storageUsageBytes(UUID ownerId) {
    return usageBytes(ownerId);
  }

  private long usageBytes(UUID ownerId) {
    long total = 0;
    List<UUID> snapshotIds =
        jdbc.sql(
                """
                SELECT s.id
                FROM snapshot s
                JOIN project p ON p.id = s.project_id
                WHERE p.owner_id = :ownerId
                """)
            .param("ownerId", ownerId)
            .query(UUID.class)
            .list();
    for (UUID snapshotId : snapshotIds) {
      total += directoryBytes(storage.snapshotDirectory(snapshotId));
      total += fileBytes(storage.zipStagingFile(snapshotId));
      total += fileBytes(storage.githubTarballStagingFile(snapshotId));
      total += directoryBytes(storage.extractionStagingDirectory(snapshotId));
    }
    List<String> artifactPaths =
        jdbc.sql(
                """
                SELECT a.rel_path
                FROM analysis_artifact a
                JOIN analysis_run r ON r.id = a.run_id
                JOIN snapshot s ON s.id = r.snapshot_id
                JOIN project p ON p.id = s.project_id
                WHERE p.owner_id = :ownerId
                """)
            .param("ownerId", ownerId)
            .query(String.class)
            .list();
    Path root = storage.root();
    for (String relPath : artifactPaths) {
      if (relPath == null || relPath.isBlank()) continue;
      Path path = root.resolve(relPath).normalize();
      if (!path.startsWith(root)) continue;
      total += fileBytes(path);
    }
    return total;
  }

  private static long directoryBytes(Path directory) {
    if (directory == null || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return 0;
    try (Stream<Path> paths = Files.walk(directory)) {
      return paths
          .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
          .mapToLong(SubmissionQuotaService::fileBytes)
          .sum();
    } catch (IOException e) {
      return 0;
    }
  }

  private static long fileBytes(Path path) {
    if (path == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return 0;
    try {
      return Files.size(path);
    } catch (IOException e) {
      return 0;
    }
  }
}
