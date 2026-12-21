package com.mirante.analysis;

import com.mirante.correlation.CorrelationException;
import com.mirante.model.ModelArtifact;
import com.mirante.model.ModelCoverage;
import com.mirante.model.ModelFlow;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.entity.Coverage;
import com.mirante.persistence.ModelGraphWriter;
import com.mirante.persistence.entity.AnalysisArtifact;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.repository.AnalysisArtifactRepository;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.CoverageRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Publicação atômica do modelo + fluxos + cobertura + run e rollback com run failed. */
@Service
public class ModelPublicationService {

  private final ModelGraphWriter graphWriter;
  private final AnalysisRunRepository runRepository;
  private final AnalysisArtifactRepository artifactRepository;
  private final CoverageRepository coverageRepository;
  private final TransactionTemplate publishTx;
  private final TransactionTemplate requiresNewTx;

  public ModelPublicationService(
      ModelGraphWriter graphWriter,
      AnalysisRunRepository runRepository,
      AnalysisArtifactRepository artifactRepository,
      CoverageRepository coverageRepository,
      PlatformTransactionManager transactionManager) {
    this.graphWriter = graphWriter;
    this.runRepository = runRepository;
    this.artifactRepository = artifactRepository;
    this.coverageRepository = coverageRepository;
    this.publishTx = new TransactionTemplate(transactionManager);
    this.requiresNewTx = new TransactionTemplate(transactionManager);
    this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  private static final class PublishCancelled extends RuntimeException {}

  public void markRunning(UUID runId) {
    requiresNewTx.executeWithoutResult(
        status -> {
          AnalysisRun run =
              runRepository
                  .findById(runId)
                  .orElseThrow(() -> new CorrelationException("RUN_NOT_FOUND", "run inexistente"));
          if ("succeeded".equals(run.status)
              || "failed".equals(run.status)
              || "cancelled".equals(run.status)) {
            throw new CorrelationException("RUN_NOT_RUNNABLE", "run já finalizado");
          }
          Instant now = Instant.now();
          run.status = "running";
          run.stage = "correlating";
          run.progress = 10;
          run.startedAt = run.startedAt == null ? now : run.startedAt;
          run.updatedAt = now;
          runRepository.save(run);
        });
  }

  /** Retorna null em sucesso, código de erro ou RUN_CANCELLED (já marcado cancelled). */
  public String publish(
      UUID runId,
      ModelArtifact model,
      ArtifactStorage.StoredArtifact artifact,
      Map<String, Object> versions) {
    return publish(runId, model, List.of(artifact), versions);
  }

  /** Publica o modelo e todos os artefatos de fatos na mesma transação (rollback atômico). */
  public String publish(
      UUID runId,
      ModelArtifact model,
      List<ArtifactStorage.StoredArtifact> artifacts,
      Map<String, Object> versions) {
    if (artifacts == null || artifacts.isEmpty()) {
      markFailed(runId, "PUBLICATION_FAILED", "Falha ao publicar o modelo");
      return "PUBLICATION_FAILED";
    }
    try {
      publishTx.executeWithoutResult(
          status -> {
            AnalysisRun run =
                runRepository
                    .findByIdForUpdate(runId)
                    .orElseThrow(() -> new IllegalStateException("run desapareceu"));
            if (run.cancelRequestedAt != null || "cancelled".equals(run.status)) {
              throw new PublishCancelled();
            }
            graphWriter.write(runId, model);
            Instant now = Instant.now();
            for (ArtifactStorage.StoredArtifact artifact : artifacts) {
              artifactRepository.save(
                  new AnalysisArtifact(
                      UUID.randomUUID(),
                      runId,
                      artifact.kind(),
                      artifact.producerId(),
                      artifact.producerVersion(),
                      artifact.schemaVersion(),
                      artifact.relPath(),
                      artifact.sha256(),
                      artifact.sizeBytes(),
                      now));
            }
            ModelCoverage coverage = model.coverage();
            Map<String, Integer> metrics =
                coverage == null || coverage.metrics() == null ? Map.of() : coverage.metrics();
            coverageRepository.save(new Coverage(runId, metrics));
            run.status = "succeeded";
            run.stage = "published";
            run.progress = 100;
            run.versions = new TreeMap<>(versions);
            run.summary = summary(model);
            run.errorCode = null;
            run.errorMessage = null;
            run.finishedAt = now;
            run.updatedAt = now;
            run.heartbeatAt = now;
            runRepository.save(run);
          });
      return null;
    } catch (PublishCancelled e) {
      markCancelled(runId);
      return "RUN_CANCELLED";
    } catch (RuntimeException e) {
      markFailed(runId, "PUBLICATION_FAILED", "Falha ao publicar o modelo");
      return "PUBLICATION_FAILED";
    }
  }

  public void markCancelled(UUID runId) {
    requiresNewTx.executeWithoutResult(
        status -> {
          runRepository
              .findById(runId)
              .ifPresent(
                  run -> {
                    if ("succeeded".equals(run.status)) return;
                    Instant now = Instant.now();
                    if (run.cancelRequestedAt == null) run.cancelRequestedAt = now;
                    run.status = "cancelled";
                    run.stage = "cancelled";
                    run.errorCode = null;
                    run.errorMessage = null;
                    run.finishedAt = now;
                    run.updatedAt = now;
                    runRepository.save(run);
                  });
        });
  }

  public void markFailed(UUID runId, String code, String message) {
    requiresNewTx.executeWithoutResult(
        status -> {
          runRepository
              .findById(runId)
              .ifPresent(
                  run -> {
                    if ("succeeded".equals(run.status) || "cancelled".equals(run.status)) return;
                    Instant now = Instant.now();
                    run.status = "failed";
                    run.stage = "failed";
                    run.errorCode = code;
                    run.errorMessage = sanitize(message);
                    run.finishedAt = now;
                    run.updatedAt = now;
                    runRepository.save(run);
                  });
        });
  }

  private static Map<String, Object> summary(ModelArtifact model) {
    Map<String, Object> summary = new TreeMap<>();
    summary.put("modelVersion", model.modelVersion());
    summary.put("nodes", model.nodes().size());
    summary.put("edges", model.edges().size());
    summary.put("flows", model.flows().size());
    summary.put(
        "flowSteps",
        model.flows().stream().mapToInt(flow -> flow.steps().size()).sum());
    summary.put(
        "truncatedFlows",
        (int) model.flows().stream().filter(ModelFlow::truncated).count());
    summary.put("evidence", model.evidence().size());
    summary.put("diagnostics", model.diagnostics().size());
    summary.put("findings", model.findings().size());
    return summary;
  }

  private static String sanitize(String message) {
    if (message == null) return "falha";
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < message.length() && out.length() < 300; i++) {
      char c = message.charAt(i);
      out.append(Character.isISOControl(c) ? ' ' : c);
    }
    return out.toString();
  }
}
