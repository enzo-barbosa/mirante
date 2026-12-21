package com.mirante.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mirante.analysis.AnalysisPipelineService;
import com.mirante.analysis.ModelPublicationService;
import com.mirante.correlation.CorrelationException;
import com.mirante.ingestion.GitHubIngestionService;
import com.mirante.ingestion.IngestionException;
import com.mirante.ingestion.SnapshotIngestionService;
import com.mirante.model.ModelArtifact;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.StorageException;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.SnapshotRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;

class RunExecutionServiceTest {

  private final RunStateService state = mock(RunStateService.class);
  private final SnapshotRepository snapshots = mock(SnapshotRepository.class);
  private final SnapshotIngestionService zipIngestion = mock(SnapshotIngestionService.class);
  private final GitHubIngestionService githubIngestion = mock(GitHubIngestionService.class);
  private final WorkerProcessRunner worker = mock(WorkerProcessRunner.class);
  private final TsWorkerProcessRunner tsWorker = mock(TsWorkerProcessRunner.class);
  private final AnalysisPipelineService pipeline = mock(AnalysisPipelineService.class);
  private final ModelPublicationService publication = mock(ModelPublicationService.class);
  private final RunExecutionService service =
      new RunExecutionService(
          state,
          snapshots,
          zipIngestion,
          githubIngestion,
          worker,
          tsWorker,
          pipeline,
          publication);

  private final UUID runId = UUID.randomUUID();
  private final UUID snapshotId = UUID.randomUUID();
  private final ClaimedRun claim = new ClaimedRun(runId, snapshotId);
  private final AnalysisPipelineService.PreparedRun prepared =
      new AnalysisPipelineService.PreparedRun(
          mock(ModelArtifact.class),
          List.of(
              new ArtifactStorage.StoredArtifact(
                  "facts",
                  "java-analyzer",
                  "0.1.0",
                  "v0",
                  "runs/" + runId + "/facts/java-analyzer-0.1.0.json",
                  "a".repeat(64),
                  2)),
          Map.of("modelVersion", "v0"));

  @BeforeEach
  void setUp() {
    when(worker.run(eq(runId), eq(snapshotId), any())).thenReturn("{}");
    when(tsWorker.runIfFrontend(eq(runId), eq(snapshotId), any())).thenReturn(Optional.empty());
    when(pipeline.prepare(runId, "{}")).thenReturn(prepared);
    when(pipeline.applyRules(prepared)).thenReturn(prepared);
  }

  private Snapshot snapshot(String sourceType, String status) {
    Instant now = Instant.now();
    return new Snapshot(
        snapshotId,
        UUID.randomUUID(),
        sourceType,
        "ref",
        "content",
        null,
        status,
        "snapshots/" + snapshotId,
        now,
        now);
  }

  private void stubPendingFlow(Snapshot pending, Snapshot ready) {
    when(snapshots.findById(snapshotId)).thenReturn(Optional.of(pending), Optional.of(ready));
  }

  private void resetMocks() {
    reset(
        state,
        snapshots,
        zipIngestion,
        githubIngestion,
        worker,
        tsWorker,
        pipeline,
        publication);
    when(tsWorker.runIfFrontend(eq(runId), eq(snapshotId), any())).thenReturn(Optional.empty());
    when(pipeline.applyRules(prepared)).thenReturn(prepared);
  }

  @Test
  void executesZipFlowUpdatingStagesInOrder() {
    Snapshot pending = snapshot("zip", "pending");
    Snapshot ready = snapshot("zip", "ready");
    stubPendingFlow(pending, ready);
    when(pipeline.publishPrepared(runId, prepared)).thenReturn(null);

    service.execute(claim);

    InOrder order = inOrder(state, zipIngestion, worker, pipeline);
    order.verify(state).updateStage(runId, "ingesting", 10);
    order.verify(zipIngestion).ingest(snapshotId, runId);
    order.verify(state).updateStage(runId, "parsing", 30);
    order.verify(worker).run(eq(runId), eq(snapshotId), any());
    order.verify(state).updateStage(runId, "correlating", 55);
    order.verify(pipeline).prepare(runId, "{}");
    order.verify(state).updateStage(runId, "applying_rules", 75);
    order.verify(pipeline).applyRules(prepared);
    order.verify(state).updateStage(runId, "publishing", 90);
    order.verify(pipeline).publishPrepared(runId, prepared);
    verifyNoInteractions(githubIngestion, publication);
    verify(pipeline, never()).discardPrepared(any());
  }

  @Test
  void executesGithubFlowAndSkipsIngestionWhenSnapshotAlreadyReady() {
    Snapshot pending = snapshot("github", "pending");
    Snapshot ready = snapshot("github", "ready");
    stubPendingFlow(pending, ready);
    when(pipeline.publishPrepared(runId, prepared)).thenReturn(null);

    service.execute(claim);

    verify(githubIngestion).ingest(snapshotId, runId);
    verifyNoInteractions(zipIngestion, publication);
    verify(pipeline).publishPrepared(runId, prepared);

    resetMocks();
    when(snapshots.findById(snapshotId)).thenReturn(Optional.of(snapshot("zip", "ready")));
    when(worker.run(eq(runId), eq(snapshotId), any())).thenReturn("{}");
    when(pipeline.prepare(runId, "{}")).thenReturn(prepared);
    when(pipeline.publishPrepared(runId, prepared)).thenReturn(null);

    service.execute(claim);

    verifyNoInteractions(zipIngestion, githubIngestion, publication);
    verify(worker).run(eq(runId), eq(snapshotId), any());
    verify(pipeline).publishPrepared(runId, prepared);
  }

  @Test
  void executesTsWorkerForFrontendAndPreparesBothFacts() {
    stubPendingFlow(snapshot("zip", "pending"), snapshot("zip", "ready"));
    when(tsWorker.runIfFrontend(eq(runId), eq(snapshotId), any()))
        .thenReturn(Optional.of("{\"ts\":true}"));
    when(pipeline.prepare(runId, "{}", "{\"ts\":true}")).thenReturn(prepared);
    when(pipeline.publishPrepared(runId, prepared)).thenReturn(null);

    service.execute(claim);

    InOrder order = inOrder(worker, tsWorker, pipeline);
    order.verify(worker).run(eq(runId), eq(snapshotId), any());
    order.verify(tsWorker).runIfFrontend(eq(runId), eq(snapshotId), any());
    order.verify(pipeline).prepare(runId, "{}", "{\"ts\":true}");
    order.verify(pipeline).publishPrepared(runId, prepared);
    verify(pipeline, never()).prepare(runId, "{}");
    verify(pipeline, never()).discardPrepared(any());
  }

  @Test
  void tsWorkerFailureAndCancellationAreHandledWithoutPipeline() {
    stubPendingFlow(snapshot("zip", "pending"), snapshot("zip", "ready"));
    when(tsWorker.runIfFrontend(eq(runId), eq(snapshotId), any()))
        .thenThrow(new WorkerException("WORKER_TIMEOUT", "Tempo excedido"));
    service.execute(claim);
    verify(publication).markFailed(runId, "WORKER_TIMEOUT", "Tempo excedido");
    verifyNoInteractions(pipeline);

    resetMocks();
    stubPendingFlow(snapshot("zip", "pending"), snapshot("zip", "ready"));
    when(tsWorker.runIfFrontend(eq(runId), eq(snapshotId), any()))
        .thenThrow(new RunCancelledException("Análise cancelada"));
    service.execute(claim);
    verify(publication).markCancelled(runId);
    verify(publication, never()).markFailed(any(), any(), any());
    verifyNoInteractions(pipeline);
  }

  @Test
  void publicationErrorDoesNotDuplicateFailureMarking() {
    stubPendingFlow(snapshot("zip", "pending"), snapshot("zip", "ready"));
    when(pipeline.publishPrepared(runId, prepared)).thenReturn("PUBLICATION_FAILED");

    service.execute(claim);

    verify(pipeline).publishPrepared(runId, prepared);
    verify(pipeline, never()).discardPrepared(any());
    verifyNoInteractions(publication);
  }

  @Test
  void stopsBeforeStartingWhenCancellationRequestedAtStart() {
    when(state.shouldStop(runId)).thenReturn(true);

    service.execute(claim);

    verify(publication).markCancelled(runId);
    verify(publication, never()).markFailed(any(), any(), any());
    verifyNoInteractions(snapshots, zipIngestion, worker, pipeline);
  }

  @Test
  void cancellationDuringWorkerMarksCancelledWithoutModel() {
    stubPendingFlow(snapshot("zip", "pending"), snapshot("zip", "ready"));
    when(worker.run(eq(runId), eq(snapshotId), any()))
        .thenThrow(new RunCancelledException("Análise cancelada"));

    service.execute(claim);

    verify(publication).markCancelled(runId);
    verify(publication, never()).markFailed(any(), any(), any());
    verifyNoInteractions(pipeline);
  }

  @Test
  void cancellationAfterPrepareDiscardsPreparedArtifact() {
    stubPendingFlow(snapshot("zip", "pending"), snapshot("zip", "ready"));
    when(state.shouldStop(runId)).thenReturn(false, false, false, false, true);

    service.execute(claim);

    verify(pipeline).prepare(runId, "{}");
    verify(pipeline).discardPrepared(prepared);
    verify(publication).markCancelled(runId);
    verify(publication, never()).markFailed(any(), any(), any());
    verify(pipeline, never()).publishPrepared(any(), any());
  }

  @Test
  void failureAfterCancelRequestedMarksCancelledInsteadOfFailed() {
    stubPendingFlow(snapshot("zip", "pending"), snapshot("zip", "ready"));
    when(state.shouldStop(runId)).thenReturn(false, true);
    doThrow(new IngestionException("ZIP_INVALID", "ZIP inválido"))
        .when(zipIngestion)
        .ingest(snapshotId, runId);

    service.execute(claim);

    verify(publication).markCancelled(runId);
    verify(publication, never()).markFailed(any(), any(), any());
    verifyNoInteractions(worker, pipeline);
  }

  @Test
  void mapsMissingOrNotReadySnapshotToIngestionFailed() {
    when(snapshots.findById(snapshotId)).thenReturn(Optional.empty());
    service.execute(claim);
    verify(publication).markFailed(runId, "INGESTION_FAILED", "Snapshot ausente");
    verifyNoInteractions(worker, pipeline);

    resetMocks();
    when(snapshots.findById(snapshotId)).thenReturn(Optional.of(snapshot("zip", "failed")));
    service.execute(claim);
    verify(publication).markFailed(runId, "INGESTION_FAILED", "Snapshot não está pronto");
    verifyNoInteractions(worker, pipeline);

    resetMocks();
    when(snapshots.findById(snapshotId)).thenReturn(Optional.of(snapshot("other", "pending")));
    service.execute(claim);
    verify(publication).markFailed(runId, "INGESTION_FAILED", "Fonte do snapshot inválida");
    verifyNoInteractions(worker, pipeline);
  }

  @Test
  void mapsIngestionWorkerCorrelationStorageAndUnexpectedFailures() {
    Snapshot pending = snapshot("zip", "pending");
    Snapshot ready = snapshot("zip", "ready");

    stubPendingFlow(pending, ready);
    doThrow(new IngestionException("ZIP_INVALID", "ZIP inválido"))
        .when(zipIngestion)
        .ingest(snapshotId, runId);
    service.execute(claim);
    verify(publication).markFailed(runId, "ZIP_INVALID", "ZIP inválido");
    verifyNoInteractions(worker, pipeline);

    resetMocks();
    stubPendingFlow(pending, ready);
    when(worker.run(eq(runId), eq(snapshotId), any()))
        .thenThrow(new WorkerException("WORKER_TIMEOUT", "Tempo excedido"));
    service.execute(claim);
    verify(publication).markFailed(runId, "WORKER_TIMEOUT", "Tempo excedido");
    verifyNoInteractions(pipeline);

    resetMocks();
    stubPendingFlow(pending, ready);
    when(worker.run(eq(runId), eq(snapshotId), any())).thenReturn("{}");
    when(pipeline.prepare(runId, "{}"))
        .thenThrow(new CorrelationException("FACTS_INVALID", "Fatos inválidos"));
    service.execute(claim);
    verify(publication).markFailed(runId, "FACTS_INVALID", "Fatos inválidos");
    verify(pipeline, never()).discardPrepared(any());

    resetMocks();
    stubPendingFlow(pending, ready);
    when(worker.run(eq(runId), eq(snapshotId), any())).thenReturn("{}");
    when(pipeline.prepare(runId, "{}"))
        .thenThrow(new StorageException("ARTIFACT_WRITE_FAILED", "detalhe interno"));
    service.execute(claim);
    verify(publication)
        .markFailed(runId, "ARTIFACT_WRITE_FAILED", "Falha no armazenamento do artefato");

    resetMocks();
    stubPendingFlow(pending, ready);
    when(worker.run(eq(runId), eq(snapshotId), any())).thenReturn("{}");
    when(pipeline.prepare(runId, "{}")).thenThrow(new IllegalStateException("boom"));
    service.execute(claim);
    verify(publication)
        .markFailed(runId, "PIPELINE_FAILED", "Falha no pipeline de análise");
  }

  @Test
  void failedPublicationExceptionDiscardsPreparedArtifactAndMarksFailed() {
    stubPendingFlow(snapshot("zip", "pending"), snapshot("zip", "ready"));
    when(pipeline.publishPrepared(runId, prepared))
        .thenThrow(new IllegalStateException("boom"));

    service.execute(claim);

    verify(pipeline).discardPrepared(prepared);
    verify(publication)
        .markFailed(runId, "PIPELINE_FAILED", "Falha no pipeline de análise");
  }

  @Test
  void logsLifecycleEventsWithoutSensitivePayloads() {
    Logger logger = (Logger) LoggerFactory.getLogger(RunExecutionService.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      stubPendingFlow(snapshot("zip", "pending"), snapshot("zip", "ready"));
      when(pipeline.publishPrepared(runId, prepared)).thenReturn(null);

      service.execute(claim);

      String messages =
          appender.list.stream()
              .map(ILoggingEvent::getFormattedMessage)
              .collect(Collectors.joining("\n"));
      assertThat(messages)
          .contains("runStarted runId=" + runId)
          .contains("runFinished runId=" + runId + " status=succeeded")
          .contains("durationMs=")
          .doesNotContain("Exception")
          .doesNotContain("SELECT ")
          .doesNotContain("secret");
    } finally {
      logger.detachAppender(appender);
      appender.stop();
    }
  }
}
