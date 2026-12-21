package com.mirante.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mirante.correlation.FactsArtifact;
import com.mirante.correlation.ModelCorrelationService;
import com.mirante.flow.FlowBuilder;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.StorageProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

class AnalysisPipelineServiceTest {

  @TempDir Path tempDir;
  private final ObjectMapper mapper = new ObjectMapper();

  private ArtifactStorage storage() {
    StorageProperties properties = new StorageProperties();
    properties.setRoot(tempDir);
    return new ArtifactStorage(properties);
  }

  private AnalysisPipelineService pipeline(
      ArtifactStorage storage, ModelPublicationService publication) {
    return new AnalysisPipelineService(
        mapper,
        new ModelCorrelationService(new FlowBuilder()),
        storage,
        publication,
        new com.mirante.rules.RuleEngine());
  }

  private static String fixture() throws Exception {
    return Files.readString(Path.of("src/test/resources/fixtures/facts/backend-fixture.json"));
  }

  @Test
  void deletesStoredArtifactWhenPublicationReturnsError() throws Exception {
    UUID runId = UUID.randomUUID();
    ArtifactStorage storage = storage();
    ModelPublicationService publication = mock(ModelPublicationService.class);
    when(publication.publish(eq(runId), any(), anyList(), any())).thenReturn("PUBLICATION_FAILED");

    PipelineResult result = pipeline(storage, publication).run(runId, fixture());

    assertThat(result.success()).isFalse();
    assertThat(result.errorCode()).isEqualTo("PUBLICATION_FAILED");
    verify(publication).markRunning(runId);
    verify(publication, never()).markFailed(any(), anyString(), anyString());
    assertThat(tempDir.resolve("runs/" + runId + "/facts/java-analyzer-0.1.0.json"))
        .doesNotExist();
  }

  @Test
  void deletesStoredArtifactAndMarksFailedOnUnexpectedPublicationException() throws Exception {
    UUID runId = UUID.randomUUID();
    ArtifactStorage storage = storage();
    ModelPublicationService publication = mock(ModelPublicationService.class);
    when(publication.publish(eq(runId), any(), anyList(), any()))
        .thenThrow(new IllegalStateException("boom"));

    PipelineResult result = pipeline(storage, publication).run(runId, fixture());

    assertThat(result.success()).isFalse();
    assertThat(result.errorCode()).isEqualTo("PIPELINE_FAILED");
    verify(publication).markFailed(runId, "PIPELINE_FAILED", "Falha no pipeline de análise");
    assertThat(tempDir.resolve("runs/" + runId + "/facts/java-analyzer-0.1.0.json"))
        .doesNotExist();
  }

  @Test
  void preparesAndCleansBothArtifactsForMultiFacts() throws Exception {
    UUID runId = UUID.randomUUID();
    ArtifactStorage storage = storage();
    String javaFacts = fixture();
    String tsFacts =
        Files.readString(Path.of("src/test/resources/fixtures/facts/frontend-fixture.json"));
    ModelPublicationService publication = mock(ModelPublicationService.class);
    when(publication.publish(eq(runId), any(), anyList(), any())).thenReturn("PUBLICATION_FAILED");
    AnalysisPipelineService pipeline = pipeline(storage, publication);

    AnalysisPipelineService.PreparedRun prepared = pipeline.prepare(runId, javaFacts, tsFacts);
    assertThat(prepared.artifacts()).hasSize(2);
    assertThat(prepared.artifacts())
        .extracting(ArtifactStorage.StoredArtifact::producerId)
        .containsExactly("java-analyzer", "ts-analyzer");
    assertThat(prepared.versions())
        .containsEntry("correlationVersion", "2")
        .containsEntry("flowBuilderVersion", "2");
    java.util.Map<?, ?> adapters = (java.util.Map<?, ?>) prepared.versions().get("adapters");
    assertThat(adapters.get("java-analyzer")).isEqualTo("0.1.0");
    assertThat(adapters.get("ts-analyzer")).isEqualTo("0.1.0");
    assertThat(adapters).hasSize(2);
    assertThat(tempDir.resolve("runs/" + runId + "/facts/java-analyzer-0.1.0.json")).exists();
    assertThat(tempDir.resolve("runs/" + runId + "/facts/ts-analyzer-0.1.0.json")).exists();

    String error = pipeline.publishPrepared(runId, prepared);
    assertThat(error).isEqualTo("PUBLICATION_FAILED");
    assertThat(tempDir.resolve("runs/" + runId + "/facts/java-analyzer-0.1.0.json"))
        .doesNotExist();
    assertThat(tempDir.resolve("runs/" + runId + "/facts/ts-analyzer-0.1.0.json"))
        .doesNotExist();
  }

  @Test
  void discardsBothArtifactsOnCancellationAfterPrepare() throws Exception {
    UUID runId = UUID.randomUUID();
    ArtifactStorage storage = storage();
    String javaFacts = fixture();
    String tsFacts =
        Files.readString(Path.of("src/test/resources/fixtures/facts/frontend-fixture.json"));
    ModelPublicationService publication = mock(ModelPublicationService.class);
    AnalysisPipelineService pipeline = pipeline(storage, publication);
    AnalysisPipelineService.PreparedRun prepared = pipeline.prepare(runId, javaFacts, tsFacts);

    pipeline.discardPrepared(prepared);

    assertThat(tempDir.resolve("runs/" + runId + "/facts/java-analyzer-0.1.0.json"))
        .doesNotExist();
    assertThat(tempDir.resolve("runs/" + runId + "/facts/ts-analyzer-0.1.0.json"))
        .doesNotExist();
  }

  @Test
  void rejectsNullOrMissingFactsBeforeStartingRun() {
    UUID runId = UUID.randomUUID();
    ArtifactStorage storage = storage();
    ModelPublicationService publication = mock(ModelPublicationService.class);

    PipelineResult result = pipeline(storage, publication).run(runId, null);

    assertThat(result.success()).isFalse();
    assertThat(result.errorCode()).isEqualTo("ARTIFACT_TOO_LARGE");
    verify(publication, never()).markRunning(any());
    verify(publication).markFailed(runId, "ARTIFACT_TOO_LARGE", "Fatos ausentes ou acima do limite");
  }

  @Test
  void marksFailedOnInvalidFactsJson() {
    UUID runId = UUID.randomUUID();
    ArtifactStorage storage = storage();
    ModelPublicationService publication = mock(ModelPublicationService.class);

    PipelineResult result = pipeline(storage, publication).run(runId, "{}");

    assertThat(result.success()).isFalse();
    assertThat(result.errorCode()).isEqualTo("FACTS_INVALID");
    verify(publication).markRunning(runId);
    verify(publication).markFailed(eq(runId), eq("FACTS_INVALID"), anyString());
    verify(publication, never()).publish(any(), any(), anyList(), any());
  }

  @Test
  void marksFailedWhenArtifactAlreadyExists() throws Exception {
    UUID runId = UUID.randomUUID();
    ArtifactStorage storage = storage();
    String factsJson = fixture();
    FactsArtifact facts = mapper.readValue(factsJson, FactsArtifact.class);
    storage.storeFacts(runId, facts.workerId(), facts.workerVersion(), facts.factsVersion(), factsJson);
    ModelPublicationService publication = mock(ModelPublicationService.class);

    PipelineResult result = pipeline(storage, publication).run(runId, factsJson);

    assertThat(result.success()).isFalse();
    assertThat(result.errorCode()).isEqualTo("ARTIFACT_EXISTS");
    verify(publication).markFailed(eq(runId), eq("ARTIFACT_EXISTS"), anyString());
    verify(publication, never()).publish(any(), any(), anyList(), any());
  }
}
