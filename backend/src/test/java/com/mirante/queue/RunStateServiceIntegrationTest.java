package com.mirante.queue;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.entity.AppUser;
import com.mirante.persistence.entity.Project;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.AppUserRepository;
import com.mirante.persistence.repository.ProjectRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.support.PostgresTestSupport;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
class RunStateServiceIntegrationTest {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
  }

  @Autowired RunStateService state;
  @Autowired JdbcClient jdbc;
  @Autowired PlatformTransactionManager transactionManager;
  @Autowired AppUserRepository users;
  @Autowired ProjectRepository projects;
  @Autowired SnapshotRepository snapshots;
  @Autowired AnalysisRunRepository runs;

  @BeforeEach
  void clearQueuedRuns() {
    jdbc.sql("DELETE FROM analysis_run WHERE status = 'queued'").update();
  }

  @Test
  void returnsEmptyWhenQueueHasNoQueuedRuns() {
    assertThat(state.claimNext()).isEmpty();
  }

  @Test
  void claimsFifoUpdatesRunStateAndDoesNotReclaim() {
    Seed first = seedQueued(Instant.now().minusSeconds(10));
    Seed second = seedQueued(Instant.now().minusSeconds(5));

    assertThat(state.claimNext())
        .contains(new ClaimedRun(first.runId(), first.snapshotId()));

    AnalysisRun running = runs.findById(first.runId()).orElseThrow();
    assertThat(running.status).isEqualTo("running");
    assertThat(running.stage).isEqualTo("ingesting");
    assertThat(running.progress).isEqualTo(10);
    assertThat(running.startedAt).isNotNull();
    assertThat(running.heartbeatAt).isNotNull();
    assertThat(running.finishedAt).isNull();
    assertThat(running.errorCode).isNull();
    assertThat(running.errorMessage).isNull();
    assertThat(runs.findById(second.runId()).orElseThrow().status).isEqualTo("queued");

    assertThat(state.claimNext())
        .contains(new ClaimedRun(second.runId(), second.snapshotId()));
    assertThat(state.claimNext()).isEmpty();
  }

  @Test
  void claimSkipsRowLockedByAnotherTransaction() throws Exception {
    Seed locked = seedQueued(Instant.now().minusSeconds(10));
    Seed next = seedQueued(Instant.now().minusSeconds(5));
    CountDownLatch rowLocked = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    TransactionTemplate transaction = new TransactionTemplate(transactionManager);
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try {
      Future<?> holder =
          executor.submit(
              () ->
                  transaction.executeWithoutResult(
                      status -> {
                        jdbc.sql("SELECT id FROM analysis_run WHERE id = :id FOR UPDATE")
                            .param("id", locked.runId())
                            .query(UUID.class)
                            .single();
                        rowLocked.countDown();
                        try {
                          if (!release.await(5, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("lock não liberado");
                          }
                        } catch (InterruptedException e) {
                          Thread.currentThread().interrupt();
                          throw new IllegalStateException(e);
                        }
                      }));
      assertThat(rowLocked.await(5, TimeUnit.SECONDS)).isTrue();

      Optional<ClaimedRun> skipped = state.claimNext();

      assertThat(skipped).contains(new ClaimedRun(next.runId(), next.snapshotId()));
      release.countDown();
      holder.get(5, TimeUnit.SECONDS);
      assertThat(state.claimNext())
          .contains(new ClaimedRun(locked.runId(), locked.snapshotId()));
    } finally {
      release.countDown();
      executor.shutdownNow();
    }
  }

  @Test
  void updateStageOnlyAppliesToRunningRunsAndValidatesInput() {
    Seed seed = seedQueued(Instant.now());

    assertThat(state.updateStage(seed.runId(), "parsing", 30)).isFalse();
    assertThat(runs.findById(seed.runId()).orElseThrow().stage).isEqualTo("queued");

    assertThat(state.claimNext()).isPresent();
    assertThat(state.updateStage(seed.runId(), "parsing", 30)).isTrue();
    AnalysisRun current = runs.findById(seed.runId()).orElseThrow();
    assertThat(current.status).isEqualTo("running");
    assertThat(current.stage).isEqualTo("parsing");
    assertThat(current.progress).isEqualTo(30);
    assertThat(current.heartbeatAt).isNotNull();

    assertThat(state.heartbeat(seed.runId())).isTrue();
    assertThat(state.heartbeat(null)).isFalse();
    assertThat(state.shouldStop(seed.runId())).isFalse();
    jdbc.sql(
            "UPDATE analysis_run SET cancel_requested_at = :now WHERE id = :id")
        .param("now", java.sql.Timestamp.from(Instant.now()))
        .param("id", seed.runId())
        .update();
    assertThat(state.shouldStop(seed.runId())).isTrue();
    assertThat(state.shouldStop(UUID.randomUUID())).isTrue();
    assertThat(state.shouldStop(null)).isTrue();
    jdbc.sql("UPDATE analysis_run SET cancel_requested_at = NULL WHERE id = :id")
        .param("id", seed.runId())
        .update();

    assertThat(state.updateStage(null, "parsing", 30)).isFalse();
    assertThat(state.updateStage(seed.runId(), null, 30)).isFalse();
    assertThat(state.updateStage(seed.runId(), " ", 30)).isFalse();
    assertThat(runs.findById(seed.runId()).orElseThrow().stage).isEqualTo("parsing");

    jdbc.sql(
            "UPDATE analysis_run SET status = 'failed', stage = 'failed' WHERE id = :id")
        .param("id", seed.runId())
        .update();
    assertThat(state.updateStage(seed.runId(), "publishing", 90)).isFalse();
    assertThat(runs.findById(seed.runId()).orElseThrow().stage).isEqualTo("failed");
  }

  private Seed seedQueued(Instant createdAt) {
    UUID userId = UUID.randomUUID();
    UUID projectId = UUID.randomUUID();
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    String email = "state-" + userId + "@example.com";
    users.save(new AppUser(userId, email, "State User", "local:" + email, createdAt));
    projects.save(new Project(projectId, userId, "Projeto", createdAt));
    snapshots.save(
        new Snapshot(
            snapshotId,
            projectId,
            "zip",
            "fixture",
            "content-" + snapshotId,
            "hash-" + snapshotId,
            "ready",
            "snapshots/" + snapshotId,
            createdAt,
            createdAt));
    runs.save(new AnalysisRun(runId, snapshotId, createdAt));
    return new Seed(snapshotId, runId);
  }

  private record Seed(UUID snapshotId, UUID runId) {}
}
