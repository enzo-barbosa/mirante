package com.mirante.queue;

import com.mirante.analysis.AnalysisPipelineService;
import com.mirante.analysis.ModelPublicationService;
import com.mirante.correlation.CorrelationException;
import com.mirante.ingestion.GitHubIngestionService;
import com.mirante.ingestion.IngestionException;
import com.mirante.ingestion.SnapshotIngestionService;
import com.mirante.persistence.StorageException;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.SnapshotRepository;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Orquestra um run reivindicado: ingestão → worker Java → correlação → publicação. */
@Service
public class RunExecutionService {

  private static final Logger log = LoggerFactory.getLogger(RunExecutionService.class);

  private final RunStateService state;
  private final SnapshotRepository snapshots;
  private final SnapshotIngestionService zipIngestion;
  private final GitHubIngestionService githubIngestion;
  private final WorkerProcessRunner workerProcess;
  private final TsWorkerProcessRunner tsWorkerProcess;
  private final AnalysisPipelineService pipeline;
  private final ModelPublicationService publication;

  public RunExecutionService(
      RunStateService state,
      SnapshotRepository snapshots,
      SnapshotIngestionService zipIngestion,
      GitHubIngestionService githubIngestion,
      WorkerProcessRunner workerProcess,
      TsWorkerProcessRunner tsWorkerProcess,
      AnalysisPipelineService pipeline,
      ModelPublicationService publication) {
    this.state = state;
    this.snapshots = snapshots;
    this.zipIngestion = zipIngestion;
    this.githubIngestion = githubIngestion;
    this.workerProcess = workerProcess;
    this.tsWorkerProcess = tsWorkerProcess;
    this.pipeline = pipeline;
    this.publication = publication;
  }

  public void execute(ClaimedRun claim) {
    UUID runId = claim.runId();
    UUID snapshotId = claim.snapshotId();
    long startedNanos = System.nanoTime();
    log.info("runStarted runId={} snapshotId={}", runId, snapshotId);
    AnalysisPipelineService.PreparedRun prepared = null;
    try {
      ensureNotCancelled(runId);
      Snapshot snapshot =
          snapshots
              .findById(snapshotId)
              .orElseThrow(
                  () -> new IngestionException("INGESTION_FAILED", "Snapshot ausente"));
      state.updateStage(runId, "ingesting", 10);
      if ("pending".equals(snapshot.status)) {
        switch (snapshot.sourceType == null ? "" : snapshot.sourceType) {
          case "zip" -> zipIngestion.ingest(snapshotId, runId);
          case "github" -> githubIngestion.ingest(snapshotId, runId);
          default ->
              throw new IngestionException("INGESTION_FAILED", "Fonte do snapshot inválida");
        }
        snapshot =
            snapshots
                .findById(snapshotId)
                .orElseThrow(
                    () -> new IngestionException("INGESTION_FAILED", "Snapshot ausente"));
      }
      ensureNotCancelled(runId);
      if (!"ready".equals(snapshot.status)) {
        throw new IngestionException("INGESTION_FAILED", "Snapshot não está pronto");
      }
      state.updateStage(runId, "parsing", 30);
      String factsJson = workerProcess.run(runId, snapshotId, monitor(runId));
      ensureNotCancelled(runId);
      Optional<String> tsFactsJson =
          tsWorkerProcess.runIfFrontend(runId, snapshotId, monitor(runId));
      ensureNotCancelled(runId);
      state.updateStage(runId, "correlating", 55);
      prepared =
          tsFactsJson.isPresent()
              ? pipeline.prepare(runId, factsJson, tsFactsJson.get())
              : pipeline.prepare(runId, factsJson);
      ensureNotCancelled(runId);
      state.updateStage(runId, "applying_rules", 75);
      ensureNotCancelled(runId);
      prepared = pipeline.applyRules(prepared);
      ensureNotCancelled(runId);
      state.updateStage(runId, "publishing", 90);
      String error = pipeline.publishPrepared(runId, prepared);
      if (error != null) {
        prepared = null;
        if ("RUN_CANCELLED".equals(error)) logCancelled(runId, startedNanos);
        else logFailed(runId, error, startedNanos);
        return;
      }
      log.info(
          "runFinished runId={} status=succeeded stage=published durationMs={}",
          runId,
          elapsedMillis(startedNanos));
    } catch (RunCancelledException e) {
      cancel(runId, prepared);
      logCancelled(runId, startedNanos);
    } catch (IngestionException e) {
      fail(runId, e.code(), e.getMessage(), prepared, startedNanos);
    } catch (WorkerException e) {
      fail(runId, e.code(), e.getMessage(), prepared, startedNanos);
    } catch (CorrelationException e) {
      fail(runId, e.code(), e.getMessage(), prepared, startedNanos);
    } catch (StorageException e) {
      fail(runId, e.code(), "Falha no armazenamento do artefato", prepared, startedNanos);
    } catch (RuntimeException e) {
      fail(runId, "PIPELINE_FAILED", "Falha no pipeline de análise", prepared, startedNanos);
    }
  }

  private WorkerProcessRunner.RunMonitor monitor(UUID runId) {
    return new WorkerProcessRunner.RunMonitor() {
      @Override
      public void heartbeat() {
        state.heartbeat(runId);
      }

      @Override
      public boolean isCancellationRequested() {
        return state.shouldStop(runId);
      }
    };
  }

  private void ensureNotCancelled(UUID runId) {
    if (state.shouldStop(runId)) {
      throw new RunCancelledException("Análise cancelada");
    }
  }

  private void cancel(UUID runId, AnalysisPipelineService.PreparedRun prepared) {
    if (prepared != null) pipeline.discardPrepared(prepared);
    publication.markCancelled(runId);
  }

  private void fail(
      UUID runId,
      String code,
      String message,
      AnalysisPipelineService.PreparedRun prepared,
      long startedNanos) {
    if (prepared != null) pipeline.discardPrepared(prepared);
    if (state.shouldStop(runId)) {
      publication.markCancelled(runId);
      logCancelled(runId, startedNanos);
    } else {
      publication.markFailed(runId, code, message);
      logFailed(runId, code, startedNanos);
    }
  }

  private static void logCancelled(UUID runId, long startedNanos) {
    log.info(
        "runFinished runId={} status=cancelled stage=cancelled durationMs={}",
        runId,
        elapsedMillis(startedNanos));
  }

  private static void logFailed(UUID runId, String code, long startedNanos) {
    log.info(
        "runFinished runId={} status=failed code={} durationMs={}",
        runId,
        code,
        elapsedMillis(startedNanos));
  }

  private static long elapsedMillis(long startedNanos) {
    return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
  }
}
