package com.mirante.queue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Claim FIFO atômico e atualização de estágio/progresso da fila no PostgreSQL. */
@Service
public class RunStateService {

  private final JdbcClient jdbc;
  private final TransactionTemplate transactions;

  public RunStateService(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
    this.jdbc = jdbc;
    this.transactions = new TransactionTemplate(transactionManager);
  }

  public Optional<ClaimedRun> claimNext() {
    return transactions.execute(
        status -> {
          List<ClaimedRun> rows =
              jdbc.sql(
                      """
                      SELECT id, snapshot_id
                      FROM analysis_run
                      WHERE status = 'queued'
                      ORDER BY created_at, id
                      LIMIT 1
                      FOR UPDATE SKIP LOCKED
                      """)
                  .query(
                      (rs, rowNum) ->
                          new ClaimedRun(
                              rs.getObject("id", UUID.class),
                              rs.getObject("snapshot_id", UUID.class)))
                  .list();
          if (rows.isEmpty()) return Optional.empty();
          ClaimedRun claimed = rows.get(0);
          Instant now = Instant.now();
          int updated =
              jdbc.sql(
                      """
                      UPDATE analysis_run
                      SET status = 'running', stage = 'ingesting', progress = 10,
                        started_at = COALESCE(started_at, :now), finished_at = NULL,
                        error_code = NULL, error_message = NULL, updated_at = :now
                      WHERE id = :runId AND status = 'queued'
                      """)
                  .param("now", Timestamp.from(now))
                  .param("runId", claimed.runId())
                  .update();
          return updated == 1 ? Optional.of(claimed) : Optional.empty();
        });
  }

  public boolean updateStage(UUID runId, String stage, int progress) {
    if (runId == null || stage == null || stage.isBlank()) return false;
    int updated =
        jdbc.sql(
                """
                UPDATE analysis_run
                SET stage = :stage, progress = :progress, updated_at = :now
                WHERE id = :runId AND status = 'running'
                """)
            .param("stage", stage)
            .param("progress", progress)
            .param("now", Timestamp.from(Instant.now()))
            .param("runId", runId)
            .update();
    return updated == 1;
  }
}
