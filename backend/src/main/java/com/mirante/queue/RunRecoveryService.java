package com.mirante.queue;

import com.mirante.persistence.ArtifactStorage;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** No startup, resolve runs presos em running (crash) e limpa artefatos/temporários parciais. */
@Service
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RunRecoveryService implements ApplicationRunner {

  public static final String INTERRUPTED_CODE = "ANALYSIS_INTERRUPTED";
  public static final String INTERRUPTED_MESSAGE = "Execução interrompida por reinício do servidor";

  private static final Logger log = LoggerFactory.getLogger(RunRecoveryService.class);

  private final JdbcClient jdbc;
  private final TransactionTemplate transactions;
  private final ArtifactStorage storage;
  private final AtomicBoolean ready = new AtomicBoolean(false);

  public RunRecoveryService(
      JdbcClient jdbc, PlatformTransactionManager transactionManager, ArtifactStorage storage) {
    this.jdbc = jdbc;
    this.transactions = new TransactionTemplate(transactionManager);
    this.storage = storage;
  }

  @Override
  public void run(ApplicationArguments args) {
    recover();
  }

  public boolean isReady() {
    return ready.get();
  }

  public int recover() {
    RecoveryResult result =
        transactions.execute(
            status -> {
              List<InterruptedRun> rows =
                  jdbc.sql(
                          """
                          SELECT id, snapshot_id, (cancel_requested_at IS NOT NULL) AS cancel_requested
                          FROM analysis_run
                          WHERE status = 'running'
                          ORDER BY id
                          FOR UPDATE
                          """)
                      .query(
                          (rs, rowNum) ->
                              new InterruptedRun(
                                  rs.getObject("id", UUID.class),
                                  rs.getObject("snapshot_id", UUID.class),
                                  rs.getBoolean("cancel_requested")))
                      .list();
              Instant now = Instant.now();
              Timestamp timestamp = Timestamp.from(now);
              List<UUID> pendingSnapshots = new ArrayList<>();
              int failed = 0;
              int cancelled = 0;
              for (InterruptedRun row : rows) {
                if (row.cancelRequested()) {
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
                      .param("runId", row.runId())
                      .update();
                  cancelled++;
                } else {
                  jdbc.sql(
                          """
                          UPDATE analysis_run
                          SET status = 'failed', stage = 'failed',
                            error_code = :code, error_message = :message,
                            finished_at = :now, updated_at = :now
                          WHERE id = :runId
                          """)
                      .param("code", INTERRUPTED_CODE)
                      .param("message", INTERRUPTED_MESSAGE)
                      .param("now", timestamp)
                      .param("runId", row.runId())
                      .update();
                  failed++;
                }
                pendingSnapshots.addAll(
                    jdbc.sql(
                            """
                            UPDATE snapshot
                            SET status = 'failed', updated_at = :now
                            WHERE id = :snapshotId AND status = 'pending'
                            RETURNING id
                            """)
                        .param("now", timestamp)
                        .param("snapshotId", row.snapshotId())
                        .query(UUID.class)
                        .list());
              }
              return new RecoveryResult(
                  List.copyOf(rows), List.copyOf(pendingSnapshots), failed, cancelled);
            });
    if (result == null) {
      ready.set(true);
      return 0;
    }
    for (InterruptedRun row : result.rows()) {
      cleanup(
          () -> storage.deleteRunDirectory(row.runId()),
          "diretório de artefatos do run interrompido");
      cleanup(
          () -> storage.deleteTree(storage.workerTempDirectory(row.runId())),
          "diretório temporário do worker interrompido");
    }
    for (UUID snapshotId : result.pendingSnapshots()) {
      cleanup(
          () -> storage.deleteIngestionStaging(snapshotId),
          "staging do snapshot interrompido");
      cleanup(
          () -> storage.deleteSnapshotDirectory(snapshotId),
          "snapshot parcial interrompido");
    }
    ready.set(true);
    if (!result.rows().isEmpty()) {
      log.info(
          "Recuperação de runs interrompidos: failed={} cancelled={} snapshotsPendentes={}",
          result.failed(),
          result.cancelled(),
          result.pendingSnapshots().size());
    }
    return result.rows().size();
  }

  private static void cleanup(Runnable action, String description) {
    try {
      action.run();
    } catch (RuntimeException e) {
      log.warn("Falha ao limpar {} ({})", description, e.getClass().getSimpleName());
    }
  }

  private record InterruptedRun(UUID runId, UUID snapshotId, boolean cancelRequested) {}

  private record RecoveryResult(
      List<InterruptedRun> rows, List<UUID> pendingSnapshots, int failed, int cancelled) {}
}
