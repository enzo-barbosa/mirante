package com.mirante.analysis;

import com.mirante.correlation.CorrelationException;
import com.mirante.correlation.FactsArtifact;
import com.mirante.correlation.FactsValidator;
import com.mirante.correlation.ModelCorrelationService;
import com.mirante.model.ModelArtifact;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.StorageException;
import com.mirante.rules.RuleEngine;
import com.mirante.rules.RuleResult;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Pipeline: fatos v0 (Java e opcionalmente TypeScript) → validação → correlação → fluxos → artefatos → publicação atômica. */
@Service
public class AnalysisPipelineService {

  private static final String CORRELATION_VERSION = ModelCorrelationService.CORRELATION_VERSION;
  private static final String FLOW_BUILDER_VERSION = com.mirante.flow.FlowBuilder.BUILDER_VERSION;

  private final ObjectMapper objectMapper;
  private final ModelCorrelationService correlationService;
  private final ArtifactStorage artifactStorage;
  private final ModelPublicationService publicationService;
  private final RuleEngine ruleEngine;

  public record PreparedRun(
      ModelArtifact model,
      List<ArtifactStorage.StoredArtifact> artifacts,
      Map<String, Object> versions,
      List<FactsArtifact> facts) {
    public PreparedRun(
        ModelArtifact model,
        List<ArtifactStorage.StoredArtifact> artifacts,
        Map<String, Object> versions) {
      this(model, artifacts, versions, List.of());
    }
  }

  public AnalysisPipelineService(
      ObjectMapper objectMapper,
      ModelCorrelationService correlationService,
      ArtifactStorage artifactStorage,
      ModelPublicationService publicationService,
      RuleEngine ruleEngine) {
    this.objectMapper = objectMapper;
    this.correlationService = correlationService;
    this.artifactStorage = artifactStorage;
    this.publicationService = publicationService;
    this.ruleEngine = ruleEngine;
  }

  public PipelineResult run(UUID runId, String factsJson) {
    return runAll(runId, Collections.singletonList(factsJson));
  }

  public PipelineResult run(UUID runId, String javaFactsJson, String tsFactsJson) {
    return runAll(runId, payloads(javaFactsJson, tsFactsJson));
  }

  private PipelineResult runAll(UUID runId, List<String> payloads) {
    if (payloads.isEmpty() || payloads.stream().anyMatch(AnalysisPipelineService::invalidPayload)) {
      publicationService.markFailed(runId, "ARTIFACT_TOO_LARGE", "Fatos ausentes ou acima do limite");
      return new PipelineResult(runId, false, "ARTIFACT_TOO_LARGE");
    }
    PreparedRun prepared = null;
    try {
      publicationService.markRunning(runId);
      prepared = applyRules(prepareAll(runId, payloads));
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

  /** Valida fatos, correlaciona/gera fluxos e grava os artefatos, sem publicar no banco. */
  public PreparedRun prepare(UUID runId, String factsJson) {
    return prepareAll(runId, Collections.singletonList(factsJson));
  }

  public PreparedRun prepare(UUID runId, String javaFactsJson, String tsFactsJson) {
    return prepareAll(runId, payloads(javaFactsJson, tsFactsJson));
  }

  private PreparedRun prepareAll(UUID runId, List<String> payloads) {
    if (payloads.isEmpty() || payloads.stream().anyMatch(AnalysisPipelineService::invalidPayload)) {
      throw new CorrelationException("ARTIFACT_TOO_LARGE", "Fatos ausentes ou acima do limite");
    }
    List<FactsArtifact> factsList = new ArrayList<>();
    Set<String> workerIds = new HashSet<>();
    for (String payload : payloads) {
      FactsArtifact facts;
      try {
        facts = objectMapper.readValue(payload, FactsArtifact.class);
      } catch (Exception e) {
        throw new CorrelationException("FACTS_INVALID", "Fatos inválidos: JSON inválido", e);
      }
      FactsValidator.validate(facts);
      if (!workerIds.add(facts.workerId())) {
        throw new CorrelationException("FACTS_INVALID", "Produtores de fatos duplicados");
      }
      factsList.add(facts);
    }
    ModelArtifact model = correlationService.correlate(factsList);
    List<ArtifactStorage.StoredArtifact> stored = new ArrayList<>();
    try {
      for (int index = 0; index < factsList.size(); index++) {
        FactsArtifact facts = factsList.get(index);
        stored.add(
            artifactStorage.storeFacts(
                runId,
                facts.workerId(),
                facts.workerVersion(),
                facts.factsVersion(),
                payloads.get(index)));
      }
    } catch (RuntimeException e) {
      for (ArtifactStorage.StoredArtifact artifact : stored) {
        deleteArtifactQuietly(artifact.relPath());
      }
      throw e;
    }
    return new PreparedRun(model, List.copyOf(stored), versions(factsList), List.copyOf(factsList));
  }

  /** Aplica o motor determinístico de regras sobre o modelo preparado e registra o rulesetVersion. */
  public PreparedRun applyRules(PreparedRun prepared) {
    if (prepared == null) return null;
    RuleResult result = ruleEngine.apply(prepared.model(), prepared.facts());
    Map<String, Object> versions = new TreeMap<>(prepared.versions());
    versions.put("rulesetVersion", result.rulesetVersion());
    return new PreparedRun(result.model(), prepared.artifacts(), versions, prepared.facts());
  }

  /** Publica o modelo atomicamente; em erro remove todos os artefatos de fatos recém-gravados. */
  public String publishPrepared(UUID runId, PreparedRun prepared) {
    String error =
        publicationService.publish(
            runId, prepared.model(), prepared.artifacts(), prepared.versions());
    if (error != null) {
      for (ArtifactStorage.StoredArtifact artifact : prepared.artifacts()) {
        deleteArtifactQuietly(artifact.relPath());
      }
    }
    return error;
  }

  public void discardPrepared(PreparedRun prepared) {
    if (prepared == null) return;
    for (ArtifactStorage.StoredArtifact artifact : prepared.artifacts()) {
      deleteArtifactQuietly(artifact.relPath());
    }
  }

  private void deleteArtifactQuietly(String relPath) {
    try {
      artifactStorage.deleteArtifact(relPath);
    } catch (RuntimeException ignored) {
      // órfão de volume será limpo pelo job de retenção; nenhum modelo parcial fica no banco
    }
  }

  private static List<String> payloads(String javaFactsJson, String tsFactsJson) {
    return tsFactsJson == null
        ? Collections.singletonList(javaFactsJson)
        : Arrays.asList(javaFactsJson, tsFactsJson);
  }

  private static boolean invalidPayload(String payload) {
    return payload == null
        || payload.getBytes(StandardCharsets.UTF_8).length
            > ArtifactStorage.MAX_ARTIFACT_BYTES;
  }

  private static Map<String, Object> versions(List<FactsArtifact> factsList) {
    Map<String, Object> versions = new TreeMap<>();
    versions.put("modelVersion", ModelCorrelationService.MODEL_VERSION);
    Map<String, Object> adapters = new TreeMap<>();
    for (FactsArtifact facts : factsList) {
      adapters.put(facts.workerId(), facts.workerVersion());
    }
    versions.put("adapters", adapters);
    versions.put("correlationVersion", CORRELATION_VERSION);
    versions.put("flowBuilderVersion", FLOW_BUILDER_VERSION);
    versions.put("rulesetVersion", null);
    return versions;
  }
}
