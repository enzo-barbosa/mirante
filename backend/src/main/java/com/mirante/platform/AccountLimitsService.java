package com.mirante.platform;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Uso atual e limites do usuário para o dashboard (F4a). */
@Service
public class AccountLimitsService {

  private final JdbcClient jdbc;
  private final LimitsProperties limits;
  private final SubmissionQuotaService quotas;

  public AccountLimitsService(
      JdbcClient jdbc, LimitsProperties limits, SubmissionQuotaService quotas) {
    this.jdbc = jdbc;
    this.limits = limits;
    this.quotas = quotas;
  }

  @Transactional(readOnly = true)
  public PlatformDtos.AccountLimitsView limits(UUID ownerId) {
    int projects =
        count(
            "SELECT count(*) FROM project WHERE owner_id = :ownerId",
            ownerId);
    int active =
        count(
            """
            SELECT count(*)
            FROM analysis_run r
            JOIN snapshot s ON s.id = r.snapshot_id
            JOIN project p ON p.id = s.project_id
            WHERE p.owner_id = :ownerId AND r.status IN ('queued', 'running')
            """,
            ownerId);
    Long queued =
        jdbc.sql("SELECT count(*) FROM analysis_run WHERE status = 'queued'")
            .query(Long.class)
            .single();
    return new PlatformDtos.AccountLimitsView(
        projects,
        ProjectService.MAX_PROJECTS_PER_USER,
        active,
        limits.getMaxActiveRunsPerUser(),
        queued == null ? 0 : queued.intValue(),
        limits.getMaxQueueSize(),
        quotas.storageUsageBytes(ownerId),
        limits.getMaxStorageBytesPerUser());
  }

  private int count(String sql, UUID ownerId) {
    Long value =
        jdbc.sql(sql).param("ownerId", ownerId).query(Long.class).single();
    return value == null ? 0 : value.intValue();
  }
}
