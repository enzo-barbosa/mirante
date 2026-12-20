package com.mirante.analysis;

import com.mirante.correlation.CorrelationException;
import com.mirante.correlation.FactsArtifact;
import com.mirante.correlation.FactsValidator;
import com.mirante.correlation.ModelCorrelationService;
import com.mirante.model.ModelArtifact;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.StorageException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Pipeline F2c: fatos v0 → validação → correlação → fluxos → artefato → publicação atômica; prepare/publish reutilizados pelo worker (F3d). */
@Service
public class AnalysisPipelineService {

  private static final String CORRELATION_VERSION = ModelCorrelationService.CORRELATION_VERSION;
  private static final String FLOW_BUILDER_VERSION = com.mirante.flow.FlowBuilder.BUILDER_VERSION;

  private final ObjectMapper objectMapper;
  private final ModelCorrelationService correlationService;
  private final ArtifactStorage artifactStorage;
  private final ModelPublicationService publicationService;

  public record PreparedRun(
      ModelArtifact model,
      ArtifactStorage.StoredArtifact artifact,
      Map<String, Object> versions) {}

  public AnalysisPipelineService(
      ObjectMapper objectMapper,
      ModelCorrelationService correlationService,
      ArtifactStorage artifactStorage,
      ModelPublicationService publicationService) {
    this.objectMapper = objectMapper;
    this.correlationService = correlationService;
    this.artifactStorage = artifactStorage;
    this.publicationService = publicationService;
  }

  public PipelineResult run(UUID runId, String factsJson) {
    if (factsJson == null
        || factsJson.getBytes(StandardCharsets.UTF_8).length
            > ArtifactStorage.MAX_ARTIFACT_BYTES) {
      publicationService.markFailed(runId, "ARTIFACT_TOO_LARGE", "Fatos ausentes ou acima do limite");
      return new PipelineResult(runId, false, "ARTIFACT_TOO_LARGE");
    }
    PreparedRun prepared = null;
    try {
      publicationService.markRunning(runId);
      prepared = prepare(runId, factsJson);
      String error = publishPrepared(runId, prepared);
      if (error != null) {
        return new PipelineResult(runId, false, error);
      }
      return new PipelineResult(runId, true, null);
    } catch (StorageException e) {
      discardPrepared(prepared);
      publicationService.markFailed(runId, e.code(), "Falha no armazenamento do artefato");
      return new PipelineResult(runId, false, e.code());
    } catch (CorrelationException e) {
      discardPrepared(prepared);
      publicationService.markFailed(runId, e.code(), e.getMessage());
      return new PipelineResult(runId, false, e.code());
    } catch (RuntimeException e) {
      discardPrepared(prepared);
      publicationService.markFailed(runId, "PIPELINE_FAILED", "Falha no pipeline de análise");
      return new PipelineResult(runId, false, "PIPELINE_FAILED");
    }
  }

  /** Valida fatos, correlaciona/gera fluxos e grava o artefato de fatos, sem publicar no banco. */
  public PreparedRun prepare(UUID runId, String factsJson) {
    if (factsJson == null
        || factsJson.getBytes(StandardCharsets.UTF_8).length
            > ArtifactStorage.MAX_ARTIFACT_BYTES) {
      throw new CorrelationException("ARTIFACT_TOO_LARGE", "Fatos ausentes ou acima do limite");
    }
    FactsArtifact facts;
    try {
      facts = objectMapper.readValue(factsJson, FactsArtifact.class);
    } catch (Exception e) {
      throw new CorrelationException("FACTS_INVALID", "Fatos inválidos: JSON inválido", e);
    }
    FactsValidator.validate(facts);
    ModelArtifact model = correlationService.correlate(facts);
    ArtifactStorage.StoredArtifact stored =
        artifactStorage.storeFacts(
            runId, facts.workerId(), facts.workerVersion(), facts.factsVersion(), factsJson);
    return new PreparedRun(model, stored, versions(facts));
  }

  /** Publica o modelo atomicamente; em erro remove o artefato de fatos recém-gravado. */
  public String publishPrepared(UUID runId, PreparedRun prepared) {
    String error =
        publicationService.publish(
            runId, prepared.model(), prepared.artifact(), prepared.versions());
    if (error != null) {
      deleteArtifactQuietly(prepared.artifact().relPath());
    }
    return error;
  }

  public void discardPrepared(PreparedRun prepared) {
    if (prepared != null) deleteArtifactQuietly(prepared.artifact().relPath());
  }

  private void deleteArtifactQuietly(String relPath) {
    try {
      artifactStorage.deleteArtifact(relPath);
    } catch (RuntimeException ignored) {
      // órfão de volume será limpo pelo job de F3; nenhum modelo parcial fica no banco
    }
  }

  private static Map<String, Object> versions(FactsArtifact facts) {
    Map<String, Object> versions = new TreeMap<>();
    versions.put("modelVersion", ModelCorrelationService.MODEL_VERSION);
    Map<String, Object> adapters = new TreeMap<>();
    adapters.put(facts.workerId(), facts.workerVersion());
    versions.put("adapters", adapters);
    versions.put("correlationVersion", CORRELATION_VERSION);
    versions.put("flowBuilderVersion", FLOW_BUILDER_VERSION);
    versions.put("rulesetVersion", null);
    return versions;
  }
}
