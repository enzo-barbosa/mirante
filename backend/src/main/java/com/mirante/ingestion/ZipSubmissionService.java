package com.mirante.ingestion;

import com.mirante.api.ApiException;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.platform.SubmissionQuotaService;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/** Recebe upload ZIP com streaming limitado, grava staging/hash e cria snapshot pending + run queued. */
@Service
public class ZipSubmissionService {

  private static final int BUFFER_SIZE = 8192;
  private static final int MAX_SOURCE_REF_LENGTH = 120;
  private static final Logger log = LoggerFactory.getLogger(ZipSubmissionService.class);

  private final SnapshotRepository snapshots;
  private final AnalysisRunRepository runs;
  private final JdbcClient jdbc;
  private final TransactionTemplate transactions;
  private final ArtifactStorage storage;
  private final IngestionProperties properties;
  private final IngestionAvailability availability;
  private final SubmissionQuotaService quotas;

  public ZipSubmissionService(
      SnapshotRepository snapshots,
      AnalysisRunRepository runs,
      JdbcClient jdbc,
      PlatformTransactionManager transactionManager,
      ArtifactStorage storage,
      IngestionProperties properties,
      IngestionAvailability availability,
      SubmissionQuotaService quotas) {
    this.snapshots = snapshots;
    this.runs = runs;
    this.jdbc = jdbc;
    this.transactions = new TransactionTemplate(transactionManager);
    this.storage = storage;
    this.properties = properties;
    this.availability = availability;
    this.quotas = quotas;
  }

  public IngestionDtos.SubmissionView submitZip(
      UUID ownerId, UUID projectId, MultipartFile file) {
    if (!ownsProject(ownerId, projectId)) {
      throw projectNotFound();
    }
    availability.requireEnabled();
    if (file == null || file.isEmpty()) {
      throw invalidUpload();
    }
    if (file.getSize() > properties.getMaxZipBytes()) {
      throw zipTooLarge();
    }
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    String sha256 = storeUpload(snapshotId, file);
    String sourceRef = sanitizeSourceRef(file.getOriginalFilename());
    Instant now = Instant.now();
    try {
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
            if (ownedProjects.isEmpty()) {
              throw projectNotFound();
            }
            quotas.checkCanSubmit(ownerId, file.getSize());
            snapshots.save(
                new Snapshot(
                    snapshotId,
                    projectId,
                    "zip",
                    sourceRef,
                    "zip:" + sha256,
                    sha256,
                    "pending",
                    "snapshots/" + snapshotId,
                    now,
                    now));
            runs.save(new AnalysisRun(runId, snapshotId, now));
          });
      return new IngestionDtos.SubmissionView(snapshotId, runId, "queued");
    } catch (RuntimeException e) {
      deleteQuietly(storage.zipStagingFile(snapshotId));
      throw e;
    }
  }

  private boolean ownsProject(UUID ownerId, UUID projectId) {
    if (ownerId == null || projectId == null) return false;
    Long count =
        jdbc.sql(
                "SELECT count(*) FROM project WHERE id = :projectId AND owner_id = :ownerId")
            .param("projectId", projectId)
            .param("ownerId", ownerId)
            .query(Long.class)
            .single();
    return count != null && count > 0;
  }

  private String storeUpload(UUID snapshotId, MultipartFile file) {
    Path temp = null;
    try {
      Path stagingDirectory = storage.ingestionStagingDirectory();
      Files.createDirectories(stagingDirectory);
      temp = Files.createTempFile(stagingDirectory, "." + snapshotId, ".upload");
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      long total = 0;
      try (InputStream in = file.getInputStream();
          OutputStream out =
              Files.newOutputStream(
                  temp,
                  StandardOpenOption.WRITE,
                  StandardOpenOption.TRUNCATE_EXISTING)) {
        byte[] buffer = new byte[BUFFER_SIZE];
        int read;
        while ((read = in.read(buffer)) != -1) {
          total += read;
          if (total > properties.getMaxZipBytes()) throw zipTooLarge();
          digest.update(buffer, 0, read);
          out.write(buffer, 0, read);
        }
      }
      if (total == 0) throw invalidUpload();
      String sha256 = HexFormat.of().formatHex(digest.digest());
      Path staging = storage.zipStagingFile(snapshotId);
      try {
        Files.move(temp, staging, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(temp, staging);
      }
      temp = null;
      return sha256;
    } catch (ApiException e) {
      deleteQuietly(temp);
      throw e;
    } catch (IOException e) {
      deleteQuietly(temp);
      throw new ApiException(
          HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Erro interno");
    } catch (NoSuchAlgorithmException e) {
      deleteQuietly(temp);
      throw new IllegalStateException("SHA-256 indisponível", e);
    }
  }

  static String sanitizeSourceRef(String original) {
    if (original == null || original.isBlank()) return "upload.zip";
    String name = original.replace('\\', '/');
    int separator = name.lastIndexOf('/');
    if (separator >= 0) name = name.substring(separator + 1);
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < name.length() && out.length() < MAX_SOURCE_REF_LENGTH; i++) {
      char c = name.charAt(i);
      if (!Character.isISOControl(c)) out.append(c);
    }
    String sanitized = out.toString().trim();
    return sanitized.isEmpty() ? "upload.zip" : sanitized;
  }

  private static void deleteQuietly(Path path) {
    if (path == null) return;
    try {
      Files.deleteIfExists(path);
    } catch (IOException e) {
      log.warn("Falha ao remover staging de upload ({})", e.getClass().getSimpleName());
    }
  }

  private static ApiException invalidUpload() {
    return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Upload inválido");
  }

  private static ApiException zipTooLarge() {
    return new ApiException(
        HttpStatus.PAYLOAD_TOO_LARGE, "ZIP_TOO_LARGE", "Arquivo ZIP acima do limite");
  }

  private static ApiException projectNotFound() {
    return new ApiException(
        HttpStatus.NOT_FOUND, "PROJECT_NOT_FOUND", "Projeto não encontrado");
  }
}
