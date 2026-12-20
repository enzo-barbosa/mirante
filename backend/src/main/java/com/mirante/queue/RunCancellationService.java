package com.mirante.queue;

import com.mirante.api.ApiException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Cancelamento owner-only: imediato em queued e sinalizado em running até o worker terminar. */
@Service
public class RunCancellationService {

  public record CancelResult(boolean async) {}

  private static final Logger log = LoggerFactory.getLogger(RunCancellationService.class);

  private final JdbcClient jdbc;
  private final TransactionTemplate transactions;

  public RunCancellationService(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
    this.jdbc = jdbc;
    this.transactions = new TransactionTemplate(transactionManager);
  }

  public CancelResult requestCancel(UUID ownerId, UUID runId) {
    if (ownerId == null || runId == null) throw runNotFound();
    CancelResult result =
        transactions.execute(
            status -> {
              List<String> rows =
                  jdbc.sql(
                          """
                          SELECT r.status
                          FROM analysis_run r
                          JOIN snapshot s ON s.id = r.snapshot_id
                          JOIN project p ON p.id = s.project_id
                          WHERE r.id = :runId AND p.owner_id = :ownerId
                          FOR UPDATE OF r
                          """)
                      .param("runId", runId)
                      .param("ownerId", ownerId)
                      .query(String.class)
                      .list();
              if (rows.isEmpty()) throw runNotFound();
              String current = rows.get(0);
              Instant now = Instant.now();
              Timestamp timestamp = Timestamp.from(now);
              if ("queued".equals(current)) {
                jdbc.sql(
                        """
                        UPDATE analysis_run
                        SET status = 'cancelled', stage = 'cancelled',
                          cancel_requested_at = COALESCE(cancel_requested_at, :now),
                          error_code = NULL, error_message = NULL,
                          finished_at = :now, updated_at = :now
                        WHERE id = :runId
                        """)
                    .param("now", timestamp)
                    .param("runId", runId)
                    .update();
                return new CancelResult(false);
              }
              if ("running".equals(current)) {
                jdbc.sql(
                        """
                        UPDATE analysis_run
                        SET cancel_requested_at = COALESCE(cancel_requested_at, :now),
                          updated_at = :now
                        WHERE id = :runId
                        """)
                    .param("now", timestamp)
                    .param("runId", runId)
                    .update();
                return new CancelResult(true);
              }
              if ("cancelled".equals(current)) {
                return new CancelResult(false);
              }
              throw new ApiException(
                  HttpStatus.CONFLICT, "RUN_NOT_CANCELLABLE", "Análise não pode ser cancelada");
            });
    CancelResult resolved = result == null ? new CancelResult(false) : result;
    log.info(
        "cancelRequested runId={} async={}",
        runId,
        resolved.async());
    return resolved;
  }

  private static ApiException runNotFound() {
    return new ApiException(HttpStatus.NOT_FOUND, "RUN_NOT_FOUND", "Run não encontrado");
  }
}
