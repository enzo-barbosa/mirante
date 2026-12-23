package com.mirante.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mirante.api.ApiException;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.entity.AppUser;
import com.mirante.persistence.entity.Project;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.AppUserRepository;
import com.mirante.persistence.repository.ProjectRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.support.PostgresTestSupport;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
    properties = {
      "app.ai.enabled=true",
      "app.ai.base-url=http://127.0.0.1:1/v1",
      "app.ai.model=quota-model",
      "app.ai.api-key=test-key",
      "app.ai.provider-name=quota-provider",
      "app.ai.timeout=5s",
      "app.ai.input-usd-per-million=2",
      "app.ai.output-usd-per-million=4",
      "app.ai.daily-requests-per-user=2",
      "app.ai.daily-tokens-per-user=1000",
      "app.ai.global-monthly-budget-usd=1"
    })
@ActiveProfiles("test")
class AiQuotaServiceIntegrationTest {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
  }

  @Autowired AiQuotaService quota;
  @Autowired JdbcClient jdbc;
  @Autowired AppUserRepository users;
  @Autowired ProjectRepository projects;
  @Autowired SnapshotRepository snapshots;
  @Autowired AnalysisRunRepository runs;

  @Test
  void reservesCompletesAndRecordsAggregatedUsage() {
    Seed seed = seed();
    Instant now = Instant.parse("2030-01-10T12:00:00Z");

    AiQuotaService.Reservation reservation =
        quota.reserve(
            seed.userId(), seed.runId(), "module", "provider", "model", 100, 50, now);
    assertThat(reservation.promptTokens()).isEqualTo(100);
    assertThat(reservation.completionTokens()).isEqualTo(50);
    assertThat(reservation.totalTokens()).isEqualTo(150);
    assertThat(reservation.costMicros()).isEqualTo(400);

    UsageRow reserved = row(reservation.id());
    assertThat(reserved.status()).isEqualTo("reserved");
    assertThat(reserved.totalTokens()).isEqualTo(150);
    assertThat(reserved.costMicros()).isEqualTo(400);

    AiQuotaService.Completion completion = quota.resolve(reservation, true, 80, 20);
    assertThat(completion.status()).isEqualTo("succeeded");
    assertThat(completion.totalTokens()).isEqualTo(100);
    assertThat(completion.costMicros()).isEqualTo(240);
    quota.recordCompletion(reservation, completion);

    UsageRow completed = row(reservation.id());
    assertThat(completed.status()).isEqualTo("succeeded");
    assertThat(completed.promptTokens()).isEqualTo(80);
    assertThat(completed.completionTokens()).isEqualTo(20);
    assertThat(completed.totalTokens()).isEqualTo(100);
    assertThat(completed.costMicros()).isEqualTo(240);

    AiQuotaService.Reservation second =
        quota.reserve(
            seed.userId(), seed.runId(), "flow", "provider", "model", 10, 20, now);
    AiQuotaService.Completion noUsage = quota.resolve(second, true, 7, null);
    assertThat(noUsage.promptTokens()).isEqualTo(10);
    assertThat(noUsage.completionTokens()).isEqualTo(20);
    assertThat(noUsage.totalTokens()).isEqualTo(30);
    assertThat(noUsage.costMicros()).isEqualTo(100);
    quota.recordCompletion(second, noUsage);
    assertThat(row(second.id()).totalTokens()).isEqualTo(30);

    AiQuotaService.DailyUsage daily = quota.dailyUsage(seed.userId(), now);
    assertThat(daily.requestsUsed()).isEqualTo(2);
    assertThat(daily.tokensUsed()).isEqualTo(130);
  }

  @Test
  void enforcesDailyRequestLimitIgnoringPreviousDays() {
    Seed seed = seed();
    Instant now = Instant.parse("2030-02-10T12:00:00Z");
    insertUsage(
        seed.userId(),
        seed.runId(),
        "succeeded",
        10,
        10,
        1000,
        0,
        Instant.parse("2030-01-31T23:59:59Z"));

    quota.reserve(seed.userId(), seed.runId(), "module", "p", "m", 10, 5, now);
    quota.reserve(seed.userId(), seed.runId(), "flow", "p", "m", 10, 5, now);

    assertThatThrownBy(
            () -> quota.reserve(seed.userId(), seed.runId(), "finding", "p", "m", 10, 5, now))
        .isInstanceOf(ApiException.class)
        .extracting(e -> ((ApiException) e).code())
        .isEqualTo("AI_QUOTA_EXCEEDED");
    assertThat(quota.dailyUsage(seed.userId(), now).requestsUsed()).isEqualTo(2);
  }

  @Test
  void enforcesDailyTokenLimitWithBoundary() {
    Seed seed = seed();
    Instant now = Instant.parse("2030-03-10T12:00:00Z");
    insertUsage(seed.userId(), seed.runId(), "succeeded", 900, 0, 900, 0, now);

    assertThatThrownBy(
            () -> quota.reserve(seed.userId(), seed.runId(), "module", "p", "m", 50, 100, now))
        .isInstanceOf(ApiException.class)
        .extracting(e -> ((ApiException) e).code())
        .isEqualTo("AI_QUOTA_EXCEEDED");

    AiQuotaService.Reservation boundary =
        quota.reserve(seed.userId(), seed.runId(), "module", "p", "m", 50, 50, now);
    assertThat(boundary.totalTokens()).isEqualTo(100);
    assertThat(quota.dailyUsage(seed.userId(), now).tokensUsed()).isEqualTo(1000);
  }

  @Test
  void enforcesGlobalMonthlyBudgetAndResetsOnNextMonth() {
    Seed seed = seed();
    Instant april = Instant.parse("2030-04-10T12:00:00Z");
    insertUsage(seed.userId(), seed.runId(), "succeeded", 0, 0, 0, 999_900, april);

    assertThat(quota.globalBudgetExhausted(april)).isFalse();
    assertThatThrownBy(
            () -> quota.reserve(seed.userId(), seed.runId(), "module", "p", "m", 60, 30, april))
        .isInstanceOf(ApiException.class)
        .extracting(e -> ((ApiException) e).code())
        .isEqualTo("AI_BUDGET_EXCEEDED");
    insertUsage(seed.userId(), seed.runId(), "succeeded", 0, 0, 0, 100, april);
    assertThat(quota.globalBudgetExhausted(april)).isTrue();

    Instant may = Instant.parse("2030-05-10T12:00:00Z");
    Seed other = seed();
    insertUsage(
        other.userId(), other.runId(), "succeeded", 0, 0, 0, 1_500_000, april);
    AiQuotaService.Reservation nextMonth =
        quota.reserve(other.userId(), other.runId(), "module", "p", "m", 10, 10, may);
    assertThat(nextMonth.costMicros()).isEqualTo(60);
    assertThat(quota.globalBudgetExhausted(may)).isFalse();
  }

  @Test
  void concurrentReservationsSerializeWithoutExceedingQuota() throws Exception {
    Seed seed = seed();
    Instant now = Instant.parse("2030-06-10T12:00:00Z");
    int attempts = 4;
    ExecutorService executor = Executors.newFixedThreadPool(attempts);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<String>> futures = new ArrayList<>();
    try {
      for (int i = 0; i < attempts; i++) {
        futures.add(
            executor.submit(
                () -> {
                  start.await();
                  try {
                    quota.reserve(
                        seed.userId(), seed.runId(), "module", "p", "m", 10, 5, now);
                    return "ok";
                  } catch (ApiException e) {
                    return e.code();
                  }
                }));
      }
      start.countDown();
      List<String> results = new ArrayList<>();
      for (Future<String> future : futures) results.add(future.get());
      assertThat(results.stream().filter("ok"::equals).count()).isEqualTo(2);
      assertThat(results.stream().filter("AI_QUOTA_EXCEEDED"::equals).count()).isEqualTo(2);
      assertThat(quota.dailyUsage(seed.userId(), now).requestsUsed()).isEqualTo(2);
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  void computesCostWithRoundingAndGlobalResetBoundary() {
    Seed seed = seed();
    Instant now = Instant.parse("2030-07-01T00:00:00Z");
    AiQuotaService.Reservation r =
        quota.reserve(seed.userId(), seed.runId(), "module", "p", "m", 1, 1, now);
    assertThat(r.costMicros()).isEqualTo(6);
    assertThat(quota.globalBudgetExhausted(Instant.parse("2030-06-30T23:59:59Z"))).isFalse();
  }

  @Test
  void reservesAndSettlesIncrementalCallsInSameUsageRow() {
    Seed seed = seed();
    Instant now = Instant.parse("2030-08-10T12:00:00Z");
    AiQuotaService.Reservation reservation =
        quota.reserve(seed.userId(), seed.runId(), "question", "p", "m", 100, 50, now);
    AiQuotaService.PendingCall first = quota.initialPending(reservation);
    AiQuotaService.PendingCall second = quota.pending(120, 50);
    quota.addPending(reservation, second, now);

    UsageRow withSecond = row(reservation.id());
    assertThat(withSecond.status()).isEqualTo("reserved");
    assertThat(withSecond.promptTokens()).isEqualTo(220);
    assertThat(withSecond.completionTokens()).isEqualTo(100);
    assertThat(withSecond.totalTokens()).isEqualTo(320);
    assertThat(withSecond.costMicros()).isEqualTo(840);

    AiQuotaService.PendingCall settledFirst = quota.settle(reservation, first, 80, 20);
    assertThat(settledFirst.promptTokens()).isEqualTo(80);
    assertThat(settledFirst.completionTokens()).isEqualTo(20);
    assertThat(settledFirst.costMicros()).isEqualTo(240);
    UsageRow afterFirst = row(reservation.id());
    assertThat(afterFirst.promptTokens()).isEqualTo(200);
    assertThat(afterFirst.completionTokens()).isEqualTo(70);
    assertThat(afterFirst.totalTokens()).isEqualTo(270);
    assertThat(afterFirst.costMicros()).isEqualTo(680);

    quota.settle(reservation, second, 70, 10);
    UsageRow afterSecond = row(reservation.id());
    assertThat(afterSecond.promptTokens()).isEqualTo(150);
    assertThat(afterSecond.completionTokens()).isEqualTo(30);
    assertThat(afterSecond.totalTokens()).isEqualTo(180);
    assertThat(afterSecond.costMicros()).isEqualTo(420);
    quota.finalizeStatus(reservation, true);
    assertThat(row(reservation.id()).status()).isEqualTo("succeeded");
    assertThat(countUsage(seed.userId())).isEqualTo(1);
  }

  @Test
  void incrementalPendingRespectsQuotaAndKeepsReservationOnFailure() {
    Seed seed = seed();
    Instant now = Instant.parse("2030-09-10T12:00:00Z");
    AiQuotaService.Reservation reservation =
        quota.reserve(seed.userId(), seed.runId(), "question", "p", "m", 100, 50, now);
    assertThatThrownBy(
            () -> quota.addPending(reservation, quota.pending(800, 200), now))
        .isInstanceOf(ApiException.class)
        .extracting(e -> ((ApiException) e).code())
        .isEqualTo("AI_QUOTA_EXCEEDED");
    UsageRow unchanged = row(reservation.id());
    assertThat(unchanged.status()).isEqualTo("reserved");
    assertThat(unchanged.totalTokens()).isEqualTo(150);
    assertThat(unchanged.costMicros()).isEqualTo(400);
    quota.finalizeStatus(reservation, false);
    assertThat(row(reservation.id()).status()).isEqualTo("failed");
  }

  private long countUsage(UUID userId) {
    Long count =
        jdbc.sql("SELECT count(*) FROM ai_usage WHERE user_id = :userId")
            .param("userId", userId)
            .query(Long.class)
            .single();
    return count == null ? 0 : count;
  }

  private UsageRow row(UUID id) {
    return jdbc.sql(
            "SELECT status, prompt_tokens, completion_tokens, total_tokens, cost_micros FROM ai_usage WHERE id = :id")
        .param("id", id)
        .query(
            (rs, rowNum) ->
                new UsageRow(
                    rs.getString("status"),
                    rs.getInt("prompt_tokens"),
                    rs.getInt("completion_tokens"),
                    rs.getInt("total_tokens"),
                    rs.getLong("cost_micros")))
        .single();
  }

  private record UsageRow(
      String status, int promptTokens, int completionTokens, int totalTokens, long costMicros) {}

  private void insertUsage(
      UUID userId,
      UUID runId,
      String status,
      int promptTokens,
      int completionTokens,
      int totalTokens,
      long costMicros,
      Instant createdAt) {
    jdbc.sql(
            """
            INSERT INTO ai_usage (
              id, user_id, run_id, request_kind, provider, model_id, status,
              prompt_tokens, completion_tokens, total_tokens, cost_micros, created_at
            ) VALUES (
              :id, :userId, :runId, 'module', 'p', 'm', :status,
              :promptTokens, :completionTokens, :totalTokens, :costMicros, :createdAt
            )
            """)
        .param("id", UUID.randomUUID())
        .param("userId", userId)
        .param("runId", runId)
        .param("status", status)
        .param("promptTokens", promptTokens)
        .param("completionTokens", completionTokens)
        .param("totalTokens", totalTokens)
        .param("costMicros", costMicros)
        .param("createdAt", Timestamp.from(createdAt))
        .update();
  }

  private Seed seed() {
    Instant now = Instant.now();
    UUID userId = UUID.randomUUID();
    UUID projectId = UUID.randomUUID();
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    String email = "quota-" + userId + "@example.com";
    users.save(new AppUser(userId, email, "Owner", "local:" + email, now));
    projects.save(new Project(projectId, userId, "Quota", now));
    snapshots.save(
        new Snapshot(
            snapshotId,
            projectId,
            "zip",
            "fixture:quota",
            "content-" + snapshotId,
            "hash-" + snapshotId,
            "ready",
            "snapshots/" + snapshotId,
            now,
            now));
    runs.save(new AnalysisRun(runId, snapshotId, now));
    return new Seed(userId, runId);
  }

  private record Seed(UUID userId, UUID runId) {}
}
