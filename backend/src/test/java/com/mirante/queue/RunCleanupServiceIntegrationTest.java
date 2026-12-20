package com.mirante.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mirante.persistence.ArtifactStorage;
import com.mirante.support.PostgresTestSupport;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@ActiveProfiles("test")
class RunCleanupServiceIntegrationTest {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
  }

  @Autowired RunCleanupService cleanupService;
  @Autowired JdbcClient jdbc;
  @Autowired ArtifactStorage storage;

  @BeforeEach
  void clearActiveRuns() {
    jdbc.sql("DELETE FROM analysis_run WHERE status IN ('queued', 'running')").update();
  }

  @Test
  void removesExpiredTerminalRunsSnapshotsVolumesAndOrphansPreservingLiveData()
      throws Exception {
    Instant now = Instant.now();
    Instant old = now.minus(Duration.ofHours(25));
    UUID userId = UUID.randomUUID();
    UUID projectId = UUID.randomUUID();
    String email = "cleanup-" + userId + "@example.com";
    insertUserAndProject(userId, projectId, email, now);

    Seed expiredFailed = seedRun(projectId, "ready", "failed", "failed", 10, old, old, null);
    Path expiredFailedRunDir = storage.root().resolve("runs").resolve(expiredFailed.runId().toString());
    Files.createDirectories(expiredFailedRunDir.resolve("facts"));
    Files.writeString(expiredFailedRunDir.resolve("facts/facts.json"), "{}");
    Files.createDirectories(storage.workerTempDirectory(expiredFailed.runId()));
    Files.writeString(storage.workerTempDirectory(expiredFailed.runId()).resolve("facts.json"), "{}");
    Path expiredFailedSnapshotDir = storage.snapshotDirectory(expiredFailed.snapshotId());
    Files.createDirectories(expiredFailedSnapshotDir);
    Files.writeString(expiredFailedSnapshotDir.resolve("pom.xml"), "<project/>");
    Files.createDirectories(storage.ingestionStagingDirectory());
    Files.writeString(storage.zipStagingFile(expiredFailed.snapshotId()), "zip");
    insertArtifact(expiredFailed.runId(), expiredFailedRunDir, now);

    Seed expiredCancelled =
        seedRun(projectId, "ready", "cancelled", "cancelled", 30, old, old, null);
    Files.createDirectories(storage.root().resolve("runs").resolve(expiredCancelled.runId().toString()));
    Files.createDirectories(storage.workerTempDirectory(expiredCancelled.runId()));
    Files.createDirectories(storage.snapshotDirectory(expiredCancelled.snapshotId()));

    UUID sharedSnapshot = insertSnapshot(projectId, "ready", now);
    Seed expiredShared = seedRunOn(sharedSnapshot, "failed", "failed", 20, old, old, null);
    Seed succeededShared = seedRunOn(sharedSnapshot, "succeeded", "published", 100, old, old, null);
    Files.createDirectories(storage.root().resolve("runs").resolve(expiredShared.runId().toString()));
    Files.createDirectories(storage.workerTempDirectory(expiredShared.runId()));
    Path sharedSnapshotDir = storage.snapshotDirectory(sharedSnapshot);
    Files.createDirectories(sharedSnapshotDir);
    Files.writeString(sharedSnapshotDir.resolve("pom.xml"), "<project/>");
    Path succeededSharedDir =
        storage.root().resolve("runs").resolve(succeededShared.runId().toString());
    Files.createDirectories(succeededSharedDir.resolve("facts"));
    Files.writeString(succeededSharedDir.resolve("facts/facts.json"), "{}");

    Seed freshFailed =
        seedRun(projectId, "ready", "failed", "failed", 10, now.minus(Duration.ofHours(1)),
            now.minus(Duration.ofHours(1)), null);
    Path freshFailedRunDir = storage.root().resolve("runs").resolve(freshFailed.runId().toString());
    Files.createDirectories(freshFailedRunDir);
    Files.createDirectories(storage.snapshotDirectory(freshFailed.snapshotId()));

    Seed oldSucceeded =
        seedRun(projectId, "ready", "succeeded", "published", 100, old, old, null);
    Path oldSucceededDir =
        storage.root().resolve("runs").resolve(oldSucceeded.runId().toString());
    Files.createDirectories(oldSucceededDir.resolve("facts"));
    Files.writeString(oldSucceededDir.resolve("facts/facts.json"), "{}");
    Files.createDirectories(storage.snapshotDirectory(oldSucceeded.snapshotId()));

    Seed queued = seedRun(projectId, "pending", "queued", "queued", 0, old, null, null);
    Files.writeString(storage.zipStagingFile(queued.snapshotId()), "queued-staging");
    Files.setLastModifiedTime(
        storage.zipStagingFile(queued.snapshotId()), FileTime.from(old));

    Seed running = seedRun(projectId, "ready", "running", "parsing", 30, old, null, null);
    Path runningWorkerDir = storage.workerTempDirectory(running.runId());
    Files.createDirectories(runningWorkerDir);
    Files.writeString(runningWorkerDir.resolve("facts.json"), "{}");
    Files.setLastModifiedTime(runningWorkerDir, FileTime.from(old));

    UUID orphanWorker = UUID.randomUUID();
    UUID orphanRun = UUID.randomUUID();
    UUID orphanSnapshot = UUID.randomUUID();
    UUID orphanZip = UUID.randomUUID();
    UUID orphanExtract = UUID.randomUUID();
    UUID orphanUpload = UUID.randomUUID();
    Path orphanWorkerDir = storage.workerTempDirectory(orphanWorker);
    Path orphanRunDir = storage.root().resolve("runs").resolve(orphanRun.toString());
    Path orphanSnapshotDir = storage.snapshotDirectory(orphanSnapshot);
    Path orphanZipFile = storage.zipStagingFile(orphanZip);
    Path orphanExtractDir = storage.extractionStagingDirectory(orphanExtract);
    Path orphanUploadFile =
        storage.ingestionStagingDirectory().resolve(".upload-" + orphanUpload + ".upload");
    Files.createDirectories(orphanWorkerDir);
    Files.writeString(orphanWorkerDir.resolve("facts.json"), "{}");
    Files.createDirectories(orphanRunDir.resolve("facts"));
    Files.writeString(orphanRunDir.resolve("facts/facts.json"), "{}");
    Files.createDirectories(orphanSnapshotDir);
    Files.writeString(orphanSnapshotDir.resolve("pom.xml"), "<project/>");
    Files.writeString(orphanZipFile, "orphan");
    Files.createDirectories(orphanExtractDir);
    Files.writeString(orphanExtractDir.resolve("file"), "orphan");
    Files.writeString(orphanUploadFile, "orphan");
    for (Path orphan :
        new Path[] {
          orphanWorkerDir, orphanRunDir, orphanSnapshotDir, orphanZipFile, orphanExtractDir,
          orphanUploadFile
        }) {
      Files.setLastModifiedTime(orphan, FileTime.from(old));
    }
    UUID freshOrphan = UUID.randomUUID();
    Path freshOrphanZip = storage.zipStagingFile(freshOrphan);
    Files.writeString(freshOrphanZip, "fresh");

    RunCleanupService.CleanupResult result = cleanupService.cleanupExpired(now);

    assertThat(result.expiredRuns()).isGreaterThanOrEqualTo(3);
    assertThat(result.expiredSnapshots()).isGreaterThanOrEqualTo(2);
    assertThat(result.orphanEntries()).isGreaterThanOrEqualTo(6);

    assertThat(runStatus(expiredFailed.runId())).isNull();
    assertThat(runStatus(expiredCancelled.runId())).isNull();
    assertThat(runStatus(expiredShared.runId())).isNull();
    assertThat(snapshotStatus(expiredFailed.snapshotId())).isNull();
    assertThat(snapshotStatus(expiredCancelled.snapshotId())).isNull();
    assertThat(snapshotStatus(sharedSnapshot)).isEqualTo("ready");
    assertThat(runStatus(succeededShared.runId())).isEqualTo("succeeded");
    assertThat(runStatus(freshFailed.runId())).isEqualTo("failed");
    assertThat(runStatus(oldSucceeded.runId())).isEqualTo("succeeded");
    assertThat(runStatus(queued.runId())).isEqualTo("queued");
    assertThat(runStatus(running.runId())).isEqualTo("running");

    assertThat(artifactRows(expiredFailed.runId())).isZero();
    assertThat(expiredFailedRunDir).doesNotExist();
    assertThat(storage.workerTempDirectory(expiredFailed.runId())).doesNotExist();
    assertThat(expiredFailedSnapshotDir).doesNotExist();
    assertThat(storage.zipStagingFile(expiredFailed.snapshotId())).doesNotExist();
    assertThat(storage.root().resolve("runs").resolve(expiredCancelled.runId().toString()))
        .doesNotExist();
    assertThat(storage.workerTempDirectory(expiredCancelled.runId())).doesNotExist();
    assertThat(storage.snapshotDirectory(expiredCancelled.snapshotId())).doesNotExist();
    assertThat(storage.root().resolve("runs").resolve(expiredShared.runId().toString()))
        .doesNotExist();
    assertThat(storage.workerTempDirectory(expiredShared.runId())).doesNotExist();
    assertThat(sharedSnapshotDir.resolve("pom.xml")).exists();
    assertThat(succeededSharedDir.resolve("facts/facts.json")).exists();
    assertThat(freshFailedRunDir).isDirectory();
    assertThat(storage.snapshotDirectory(freshFailed.snapshotId())).isDirectory();
    assertThat(oldSucceededDir.resolve("facts/facts.json")).exists();
    assertThat(storage.snapshotDirectory(oldSucceeded.snapshotId())).isDirectory();
    assertThat(storage.zipStagingFile(queued.snapshotId())).exists();
    assertThat(runningWorkerDir.resolve("facts.json")).exists();

    assertThat(orphanWorkerDir).doesNotExist();
    assertThat(orphanRunDir).doesNotExist();
    assertThat(orphanSnapshotDir).doesNotExist();
    assertThat(orphanZipFile).doesNotExist();
    assertThat(orphanExtractDir).doesNotExist();
    assertThat(orphanUploadFile).doesNotExist();
    assertThat(freshOrphanZip).exists();

    assertThatThrownBy(() -> cleanupService.cleanupExpired(null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private void insertUserAndProject(UUID userId, UUID projectId, String email, Instant now)
      throws IOException {
    jdbc.sql(
            "INSERT INTO app_user (id, email, display_name, created_at) VALUES (:id, :email, 'Cleanup', :now)")
        .param("id", userId)
        .param("email", email)
        .param("now", Timestamp.from(now))
        .update();
    jdbc.sql("INSERT INTO project (id, owner_id, name, created_at) VALUES (:id, :owner, 'Cleanup', :now)")
        .param("id", projectId)
        .param("owner", userId)
        .param("now", Timestamp.from(now))
        .update();
    Files.createDirectories(storage.ingestionStagingDirectory());
  }

  private Seed seedRun(
      UUID projectId,
      String snapshotStatus,
      String runStatus,
      String stage,
      int progress,
      Instant createdAt,
      Instant finishedAt,
      Instant cancelRequestedAt) {
    return seedRunOn(
        insertSnapshot(projectId, snapshotStatus, createdAt),
        runStatus,
        stage,
        progress,
        createdAt,
        finishedAt,
        cancelRequestedAt);
  }

  private UUID insertSnapshot(UUID projectId, String status, Instant now) {
    UUID snapshotId = UUID.randomUUID();
    jdbc.sql(
            """
            INSERT INTO snapshot
              (id, project_id, source_type, source_ref, content_ref, content_hash, status,
               root_path, created_at, updated_at)
            VALUES (:id, :projectId, 'zip', 'seed.zip', 'zip:seed', 'seed', :status,
                    :rootPath, :now, :now)
            """)
        .param("id", snapshotId)
        .param("projectId", projectId)
        .param("status", status)
        .param("rootPath", "snapshots/" + snapshotId)
        .param("now", Timestamp.from(now))
        .update();
    return snapshotId;
  }

  private Seed seedRunOn(
      UUID snapshotId,
      String status,
      String stage,
      int progress,
      Instant createdAt,
      Instant finishedAt,
      Instant cancelRequestedAt) {
    UUID runId = UUID.randomUUID();
    jdbc.sql(
            """
            INSERT INTO analysis_run
              (id, snapshot_id, status, stage, progress, created_at, started_at, finished_at,
               updated_at, heartbeat_at, cancel_requested_at)
            VALUES (:id, :snapshotId, :status, :stage, :progress, :created, :started, :finished,
                    :created, :heartbeat, :cancelRequested)
            """)
        .param("id", runId)
        .param("snapshotId", snapshotId)
        .param("status", status)
        .param("stage", stage)
        .param("progress", progress)
        .param("created", Timestamp.from(createdAt))
        .param("started", status.equals("queued") ? null : Timestamp.from(createdAt))
        .param("finished", finishedAt == null ? null : Timestamp.from(finishedAt))
        .param("heartbeat", status.equals("queued") ? null : Timestamp.from(createdAt))
        .param(
            "cancelRequested",
            cancelRequestedAt == null ? null : Timestamp.from(cancelRequestedAt))
        .update();
    return new Seed(snapshotId, runId);
  }

  private void insertArtifact(UUID runId, Path runDir, Instant now) throws IOException {
    Path facts = runDir.resolve("facts/facts.json");
    Files.createDirectories(facts.getParent());
    Files.writeString(facts, "{}");
    jdbc.sql(
            """
            INSERT INTO analysis_artifact
              (id, run_id, kind, producer_id, producer_version, schema_version, rel_path,
               sha256, size_bytes, created_at)
            VALUES (:id, :runId, 'facts', 'java-analyzer', '0.1.0', 'v0', :relPath,
                    :sha, 2, :now)
            """)
        .param("id", UUID.randomUUID())
        .param("runId", runId)
        .param("relPath", "runs/" + runId + "/facts/facts.json")
        .param("sha", "a".repeat(64))
        .param("now", Timestamp.from(now))
        .update();
  }

  private String runStatus(UUID runId) {
    return jdbc.sql("SELECT status FROM analysis_run WHERE id = :id")
        .param("id", runId)
        .query(String.class)
        .list()
        .stream()
        .findFirst()
        .orElse(null);
  }

  private String snapshotStatus(UUID snapshotId) {
    return jdbc.sql("SELECT status FROM snapshot WHERE id = :id")
        .param("id", snapshotId)
        .query(String.class)
        .list()
        .stream()
        .findFirst()
        .orElse(null);
  }

  private long artifactRows(UUID runId) {
    return jdbc.sql("SELECT count(*) FROM analysis_artifact WHERE run_id = :runId")
        .param("runId", runId)
        .query(Long.class)
        .single();
  }

  private record Seed(UUID snapshotId, UUID runId) {}
}
