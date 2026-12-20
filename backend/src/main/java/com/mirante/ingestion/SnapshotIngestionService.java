package com.mirante.ingestion;

import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.SnapshotRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Executa a ingestão de um snapshot ZIP pending, publica snapshot ready ou failed e diagnósticos. */
@Service
public class SnapshotIngestionService {

  private static final Logger log = LoggerFactory.getLogger(SnapshotIngestionService.class);

  private final SnapshotRepository snapshots;
  private final JdbcClient jdbc;
  private final TransactionTemplate transactions;
  private final ArtifactStorage storage;
  private final IngestionProperties properties;
  private final ZipArchiveExtractor extractor;
  private final IngestionDiagnosticWriter diagnosticWriter;

  public SnapshotIngestionService(
      SnapshotRepository snapshots,
      JdbcClient jdbc,
      PlatformTransactionManager transactionManager,
      ArtifactStorage storage,
      IngestionProperties properties,
      ZipArchiveExtractor extractor,
      IngestionDiagnosticWriter diagnosticWriter) {
    this.snapshots = snapshots;
    this.jdbc = jdbc;
    this.transactions = new TransactionTemplate(transactionManager);
    this.storage = storage;
    this.properties = properties;
    this.extractor = extractor;
    this.diagnosticWriter = diagnosticWriter;
  }

  public ArchiveExtractionResult ingest(UUID snapshotId, UUID runId) {
    if (snapshotId == null || runId == null) {
      throw new IngestionException("INGESTION_FAILED", "Snapshot ou run ausente");
    }
    Snapshot snapshot =
        snapshots
            .findById(snapshotId)
            .orElseThrow(
                () -> new IngestionException("INGESTION_FAILED", "Snapshot ausente"));
    if (!"pending".equals(snapshot.status)) {
      throw new IngestionException("INGESTION_FAILED", "Snapshot não está pending");
    }
    Long runCount =
        jdbc.sql(
                "SELECT count(*) FROM analysis_run WHERE id = :runId AND snapshot_id = :snapshotId")
            .param("runId", runId)
            .param("snapshotId", snapshotId)
            .query(Long.class)
            .single();
    if (runCount == null || runCount == 0) {
      throw new IngestionException("INGESTION_FAILED", "Run inválido para o snapshot");
    }

    Path zip = storage.zipStagingFile(snapshotId);
    Path staging = storage.extractionStagingDirectory(snapshotId);
    try {
      validateZipFile(zip);
      if (Files.exists(staging, LinkOption.NOFOLLOW_LINKS)) {
        storage.deleteTree(staging);
      }
      Files.createDirectories(staging);
      ArchiveExtractionResult result = extractor.extract(zip, staging, properties);
      storage.promoteExtraction(snapshotId, staging);
      try {
        transactions.executeWithoutResult(
            status -> {
              Snapshot current =
                  snapshots
                      .findById(snapshotId)
                      .orElseThrow(
                          () ->
                              new IngestionException(
                                  "INGESTION_FAILED", "Snapshot ausente"));
              current.status = "ready";
              current.updatedAt = Instant.now();
              snapshots.save(current);
              diagnosticWriter.write(runId, result.diagnostics());
            });
      } catch (RuntimeException e) {
        deleteSnapshotQuietly(snapshotId);
        throw e;
      }
      cleanupStagingQuietly(snapshotId);
      return result;
    } catch (IngestionException e) {
      markFailedQuietly(snapshotId, e.code());
      cleanupFailureQuietly(snapshotId);
      throw e;
    } catch (IOException | RuntimeException e) {
      markFailedQuietly(snapshotId, "INGESTION_FAILED");
      cleanupFailureQuietly(snapshotId);
      throw new IngestionException("INGESTION_FAILED", "Falha na ingestão");
    }
  }

  private void validateZipFile(Path zip) {
    if (!Files.isRegularFile(zip, LinkOption.NOFOLLOW_LINKS)) {
      throw new IngestionException("ZIP_INVALID", "ZIP inválido ou ausente");
    }
    try {
      long size = Files.size(zip);
      if (size > properties.getMaxZipBytes()) {
        throw new IngestionException("ZIP_TOO_LARGE", "Arquivo ZIP acima do limite");
      }
      if (size == 0) throw new IngestionException("ZIP_INVALID", "ZIP inválido ou vazio");
    } catch (IOException e) {
      throw new IngestionException("ZIP_INVALID", "ZIP inválido ou ausente");
    }
  }

  private void markFailedQuietly(UUID snapshotId, String code) {
    try {
      transactions.executeWithoutResult(
          status ->
              snapshots
                  .findById(snapshotId)
                  .ifPresent(
                      snapshot -> {
                        if ("ready".equals(snapshot.status)) return;
                        snapshot.status = "failed";
                        snapshot.updatedAt = Instant.now();
                        snapshots.save(snapshot);
                      }));
    } catch (RuntimeException e) {
      log.warn(
          "Falha ao marcar snapshot como failed ({}, {})",
          code,
          e.getClass().getSimpleName());
    }
  }

  private void cleanupStagingQuietly(UUID snapshotId) {
    try {
      storage.deleteIngestionStaging(snapshotId);
    } catch (RuntimeException e) {
      log.warn(
          "Falha ao limpar staging de ingestão ({})", e.getClass().getSimpleName());
    }
  }

  private void cleanupFailureQuietly(UUID snapshotId) {
    cleanupStagingQuietly(snapshotId);
    deleteSnapshotQuietly(snapshotId);
  }

  private void deleteSnapshotQuietly(UUID snapshotId) {
    try {
      storage.deleteSnapshotDirectory(snapshotId);
    } catch (RuntimeException e) {
      log.warn(
          "Falha ao limpar snapshot parcial ({})", e.getClass().getSimpleName());
    }
  }
}
