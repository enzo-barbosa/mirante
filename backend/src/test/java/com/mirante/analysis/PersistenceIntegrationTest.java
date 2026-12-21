package com.mirante.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.correlation.FactsArtifact;
import com.mirante.correlation.ModelCorrelationService;
import com.mirante.model.ModelArtifact;
import com.mirante.model.ModelEdge;
import com.mirante.model.ModelFinding;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.ModelQueryRepository;
import com.mirante.persistence.entity.AnalysisArtifact;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.entity.AppUser;
import com.mirante.persistence.entity.Coverage;
import com.mirante.persistence.entity.Project;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.AnalysisArtifactRepository;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.AppUserRepository;
import com.mirante.persistence.repository.CoverageRepository;
import com.mirante.persistence.repository.ProjectRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.rules.RuleEngine;
import com.mirante.rules.RuleRegistry;
import com.mirante.support.PostgresTestSupport;
import com.mirante.support.RuleFactsDemo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@ActiveProfiles("test")
class PersistenceIntegrationTest {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
  }

  @Autowired AppUserRepository users;
  @Autowired ProjectRepository projects;
  @Autowired SnapshotRepository snapshots;
  @Autowired AnalysisRunRepository runs;
  @Autowired AnalysisArtifactRepository artifacts;
  @Autowired CoverageRepository coverages;
  @Autowired AnalysisPipelineService pipeline;
  @Autowired ModelCorrelationService correlationService;
  @Autowired ModelPublicationService publicationService;
  @Autowired ArtifactStorage storage;
  @Autowired ModelQueryRepository queries;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcClient jdbc;
  @TempDir Path tempDir;

  @Test
  void pipelinePersistsCorrelatedModelFlowsArtifactAndCoverage() throws Exception {
    Seed seed = seed();
    String factsJson = factsJson();
    FactsArtifact facts = objectMapper.readValue(factsJson, FactsArtifact.class);
    ModelArtifact expectedModel = correlationService.correlate(facts);

    PipelineResult result = pipeline.run(seed.runId(), factsJson);

    assertThat(result.success()).isTrue();
    assertThat(result.errorCode()).isNull();

    AnalysisRun run = runs.findById(seed.runId()).orElseThrow();
    assertThat(run.status).isEqualTo("succeeded");
    assertThat(run.stage).isEqualTo("published");
    assertThat(run.progress).isEqualTo(100);
    assertThat(run.errorCode).isNull();
    assertThat(run.errorMessage).isNull();
    assertThat(run.startedAt).isNotNull();
    assertThat(run.finishedAt).isNotNull();
    assertThat(run.updatedAt).isNotNull();
    assertThat(run.versions)
        .containsEntry("modelVersion", "v0")
        .containsEntry("correlationVersion", "2")
        .containsEntry("flowBuilderVersion", "2");
    assertThat(run.versions.get("rulesetVersion")).isEqualTo(com.mirante.rules.RuleRegistry.rulesetVersion());
    assertThat(((Map<?, ?>) run.versions.get("adapters")).get("java-analyzer"))
        .isEqualTo("0.1.0");
    assertThat(run.summary)
        .containsEntry("modelVersion", "v0")
        .containsEntry("nodes", expectedModel.nodes().size())
        .containsEntry("edges", expectedModel.edges().size())
        .containsEntry("flows", 1)
        .containsEntry("flowSteps", 8)
        .containsEntry("truncatedFlows", 0)
        .containsEntry("findings", 0);

    List<AnalysisArtifact> storedArtifacts =
        artifacts.findByRunIdOrderByKindAscProducerIdAsc(seed.runId());
    assertThat(storedArtifacts).hasSize(1);
    AnalysisArtifact artifact = storedArtifacts.get(0);
    byte[] bytes = factsJson.getBytes(StandardCharsets.UTF_8);
    String expectedSha =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    assertThat(artifact.kind).isEqualTo("facts");
    assertThat(artifact.producerId).isEqualTo("java-analyzer");
    assertThat(artifact.producerVersion).isEqualTo("0.1.0");
    assertThat(artifact.schemaVersion).isEqualTo("v0");
    assertThat(artifact.relPath)
        .isEqualTo("runs/" + seed.runId() + "/facts/java-analyzer-0.1.0.json");
    assertThat(artifact.sha256).isEqualTo(expectedSha);
    assertThat(artifact.sizeBytes).isEqualTo(bytes.length);
    assertThat(storage.readArtifact(artifact.relPath)).isEqualTo(bytes);
    assertThat(storage.root().resolve(artifact.relPath)).exists();

    Coverage coverage = coverages.findById(seed.runId()).orElseThrow();
    assertThat(coverage.metrics)
        .containsEntry("model.nodes", 14)
        .containsEntry("model.edges", 10)
        .containsEntry("model.flows", 1)
        .containsEntry("worker.java.call_sites", 4)
        .containsEntry("correlation.interface_dispatch_edges", 1);
    assertThat(queries.coverageMetrics(seed.runId())).isEqualTo(coverage.metrics);

    assertThat(queries.countEvidence(seed.runId())).isEqualTo(expectedModel.evidence().size());
    assertThat(queries.countNodes(seed.runId())).isEqualTo(14);
    assertThat(queries.countEdges(seed.runId())).isEqualTo(10);
    assertThat(queries.countFlows(seed.runId())).isEqualTo(1);
    assertThat(queries.countFlowSteps(seed.runId())).isEqualTo(8);
    assertThat(queries.countDiagnostics(seed.runId())).isZero();
    long expectedNodeEvidence =
        expectedModel.nodes().stream().mapToLong(n -> n.evidenceIds().size()).sum();
    long expectedEdgeEvidence =
        expectedModel.edges().stream().mapToLong(e -> e.evidenceIds().size()).sum();
    assertThat(queries.countNodeEvidence(seed.runId())).isEqualTo(expectedNodeEvidence);
    assertThat(queries.countEdgeEvidence(seed.runId())).isEqualTo(expectedEdgeEvidence);

    ModelQueryRepository.NodeRow implNode =
        queries
            .node(seed.runId(), "function:java:com.example.shop.service.OrderServiceImpl#place(Order)")
            .orElseThrow();
    assertThat(implNode.kind()).isEqualTo("function");
    assertThat(implNode.layer()).isEqualTo("backend.service");
    assertThat(implNode.parentKey()).isEqualTo("type:java:com.example.shop.service.OrderServiceImpl");
    assertThat(implNode.metadataJson()).contains("\"ownerKey\"");
    assertThat(implNode.derivation()).isEqualTo("direct");

    assertThat(queries.searchNodeKeys(seed.runId(), "place"))
        .contains(
            "function:java:com.example.shop.service.OrderService#place(Order)",
            "function:java:com.example.shop.service.OrderServiceImpl#place(Order)");
    assertThat(queries.searchNodeKeys(seed.runId(), "payments.example.com"))
        .contains("external_service:http:https://payments.example.com");
    assertThat(queries.searchNodeKeys(seed.runId(), "no-such-symbol")).isEmpty();

    assertThat(queries.edgeKinds(seed.runId()))
        .contains("calls", "handled_by", "implements", "writes", "calls_external", "maps_to", "depends_on");
    List<String> flowKeys = queries.flowKeys(seed.runId());
    assertThat(flowKeys).hasSize(1);
    List<ModelQueryRepository.FlowStepRow> steps = queries.flowSteps(seed.runId(), flowKeys.get(0));
    assertThat(steps).hasSize(8);
    assertThat(steps.get(0).nodeKey()).isEqualTo("endpoint:http:POST:/api/orders");
    assertThat(steps.get(0).parentStepKey()).isNull();
    assertThat(steps.get(0).viaEdgeKey()).isNull();
    assertThat(steps.get(0).primary()).isTrue();
    assertThat(steps.get(1).parentStepKey()).isEqualTo("s0");
    assertThat(steps.get(1).viaEdgeKey()).startsWith("edge:handled_by:");
    assertThat(steps.get(2).nodeKey())
        .isEqualTo("function:java:com.example.shop.service.OrderService#place(Order)");
    assertThat(steps.get(3).nodeKey())
        .isEqualTo("function:java:com.example.shop.service.OrderServiceImpl#place(Order)");
    assertThat(steps.get(3).viaEdgeKey()).startsWith("edge:calls:dispatch:");
    assertThat(steps.get(4).nodeKey())
        .isEqualTo("function:java:com.example.shop.repository.OrderRepository#save(Order)");
    assertThat(steps.get(5).nodeKey()).isEqualTo("table:postgres:public.orders");
    assertThat(steps.get(5).primary()).isTrue();
    assertThat(steps.get(6).nodeKey()).isEqualTo("unresolved:java:dynamic:0123456789abcdef");
    assertThat(steps.get(6).primary()).isFalse();
    assertThat(steps.get(6).parentStepKey()).isEqualTo("s3");
    assertThat(steps.get(6).branchIndex()).isEqualTo(1);
    assertThat(steps.get(7).nodeKey()).isEqualTo("external_service:http:https://payments.example.com");
    assertThat(steps.get(7).branchIndex()).isEqualTo(2);
    assertThat(steps).allSatisfy(step -> assertThat(step.cycleTargetStepKey()).isNull());
  }

  @Test
  void pipelinePersistsMultiStackModelWithTwoArtifactsVersionsAndE2eFlows() throws Exception {
    Seed seed = seed();
    String backendJson = multiBackendFactsJson();
    String frontendJson = frontendFactsJson();
    FactsArtifact backend = objectMapper.readValue(backendJson, FactsArtifact.class);
    FactsArtifact frontend = objectMapper.readValue(frontendJson, FactsArtifact.class);
    ModelArtifact expectedModel =
        correlationService.correlate(List.of(frontend, backend));

    PipelineResult result = pipeline.run(seed.runId(), backendJson, frontendJson);

    assertThat(result.success()).isTrue();
    AnalysisRun run = runs.findById(seed.runId()).orElseThrow();
    assertThat(run.status).isEqualTo("succeeded");
    assertThat(run.versions)
        .containsEntry("correlationVersion", "2")
        .containsEntry("flowBuilderVersion", "2");
    Map<?, ?> adapters = (Map<?, ?>) run.versions.get("adapters");
    assertThat(adapters.get("java-analyzer")).isEqualTo("0.1.0");
    assertThat(adapters.get("ts-analyzer")).isEqualTo("0.1.0");
    assertThat(((Number) run.summary.get("flows")).intValue())
        .isEqualTo(expectedModel.flows().size());
    assertThat(((Number) run.summary.get("flowSteps")).intValue())
        .isEqualTo(expectedModel.flows().stream().mapToInt(flow -> flow.steps().size()).sum());

    List<AnalysisArtifact> storedArtifacts =
        artifacts.findByRunIdOrderByKindAscProducerIdAsc(seed.runId());
    assertThat(storedArtifacts).hasSize(2);
    assertThat(storedArtifacts)
        .extracting(artifact -> artifact.producerId)
        .containsExactly("java-analyzer", "ts-analyzer");
    assertThat(storedArtifacts.get(0).relPath)
        .isEqualTo("runs/" + seed.runId() + "/facts/java-analyzer-0.1.0.json");
    assertThat(storedArtifacts.get(1).relPath)
        .isEqualTo("runs/" + seed.runId() + "/facts/ts-analyzer-0.1.0.json");
    assertThat(storage.readArtifact(storedArtifacts.get(0).relPath))
        .isEqualTo(backendJson.getBytes(StandardCharsets.UTF_8));
    assertThat(storage.readArtifact(storedArtifacts.get(1).relPath))
        .isEqualTo(frontendJson.getBytes(StandardCharsets.UTF_8));

    Coverage coverage = coverages.findById(seed.runId()).orElseThrow();
    assertThat(coverage.metrics)
        .containsEntry("worker.java.call_sites", 4)
        .containsEntry("worker.typescript.http_calls", 5)
        .containsEntry("correlation.http_calls", 5)
        .containsEntry("correlation.http_calls_linked", 2)
        .containsEntry("correlation.http_calls_ambiguous", 1)
        .containsEntry("correlation.http_calls_unlinked", 2)
        .containsEntry("model.edges.http_calls", 6)
        .containsEntry("model.edges.renders", 1);
    assertThat(queries.countNodes(seed.runId())).isEqualTo(expectedModel.nodes().size());
    assertThat(queries.countEdges(seed.runId())).isEqualTo(expectedModel.edges().size());
    assertThat(queries.countFlows(seed.runId())).isEqualTo(5);
    assertThat(queries.countDiagnostics(seed.runId())).isEqualTo(4);
    assertThat(queries.edgeKinds(seed.runId())).contains("http_calls", "renders");
    assertThat(queries.node(seed.runId(), "ui_component:ts:frontend/src/components/OrderCard.tsx#OrderCard")
            .orElseThrow()
            .layer())
        .isEqualTo("frontend.ui");
    assertThat(queries.node(seed.runId(), "module:frontend:shop-web").orElseThrow().layer())
        .isEqualTo("frontend.module");
    List<String> flowKeys = queries.flowKeys(seed.runId());
    String e2eKey =
        flowKeys.stream().filter(key -> key.startsWith("flow:e2e:")).findFirst().orElseThrow();
    List<ModelQueryRepository.FlowStepRow> e2eSteps =
        queries.flowSteps(seed.runId(), e2eKey);
    assertThat(e2eSteps).isNotEmpty();
    assertThat(e2eSteps.get(0).nodeKey())
        .isIn(
            "ui_component:ts:frontend/src/components/OrderCard.tsx#OrderCard",
            "function:ts:frontend/src/hooks/useOrders.ts#useOrders");
    assertThat(e2eSteps).anySatisfy(step -> assertThat(step.nodeKey()).startsWith("endpoint:http:"));
  }

  @Test
  void pipelinePersistsRuleFindingsAnchorsEvidenceRulesetVersionAndCascades() throws Exception {
    Seed seed = seed();
    String ruleFactsJson = RuleFactsDemo.factsJson(tempDir.resolve("rule-facts.json"));

    PipelineResult result = pipeline.run(seed.runId(), ruleFactsJson);

    assertThat(result.success()).isTrue();
    AnalysisRun run = runs.findById(seed.runId()).orElseThrow();
    assertThat(run.status).isEqualTo("succeeded");
    assertThat(run.versions).containsEntry("rulesetVersion", RuleRegistry.rulesetVersion());
    assertThat(run.summary).containsEntry("findings", 6);
    Coverage coverage = coverages.findById(seed.runId()).orElseThrow();
    assertThat(coverage.metrics)
        .containsEntry("model.findings", 6)
        .containsEntry("rules.evaluated", 5)
        .containsEntry("rules.errors", 0)
        .containsEntry("rules.findings.PERF-001", 3)
        .containsEntry("rules.findings.PERF-002", 0)
        .containsEntry("rules.findings.PERF-003", 1)
        .containsEntry("rules.findings.PERF-004", 1)
        .containsEntry("rules.findings.PERF-005", 1);
    assertThat(queries.coverageMetrics(seed.runId())).isEqualTo(coverage.metrics);

    assertThat(jdbc.sql("SELECT count(*) FROM finding WHERE run_id = :runId")
            .param("runId", seed.runId()).query(Long.class).single())
        .isEqualTo(6L);
    assertThat(jdbc.sql("SELECT count(*) FROM finding WHERE run_id = :runId AND fingerprint <> finding_key")
            .param("runId", seed.runId()).query(Long.class).single())
        .isZero();
    assertThat(jdbc.sql(
            """
            SELECT count(*) FROM finding f
            WHERE f.run_id = :runId
              AND (NOT EXISTS (SELECT 1 FROM finding_anchor a WHERE a.finding_id = f.id)
                OR NOT EXISTS (SELECT 1 FROM finding_evidence fe WHERE fe.finding_id = f.id))
            """)
        .param("runId", seed.runId()).query(Long.class).single())
        .isZero();
    assertThat(jdbc.sql(
            "SELECT count(*) FROM finding_anchor a JOIN finding f ON f.id = a.finding_id WHERE f.run_id = :runId")
        .param("runId", seed.runId()).query(Long.class).single())
        .isPositive();
    assertThat(jdbc.sql(
            "SELECT count(*) FROM finding_evidence fe JOIN finding f ON f.id = fe.finding_id WHERE f.run_id = :runId")
        .param("runId", seed.runId()).query(Long.class).single())
        .isPositive();
    assertThat(jdbc.sql(
            "SELECT count(DISTINCT anchor_type) FROM finding_anchor a JOIN finding f ON f.id = a.finding_id WHERE f.run_id = :runId")
        .param("runId", seed.runId()).query(Long.class).single())
        .isEqualTo(3L);
    assertThat(jdbc.sql(
            """
            SELECT recommendation->>'action' FROM finding
            WHERE run_id = :runId AND rule_id = 'PERF-005'
            """)
        .param("runId", seed.runId()).query(String.class).single())
        .isNotBlank();
    List<Long> findingIds =
        jdbc.sql("SELECT id FROM finding WHERE run_id = :runId ORDER BY id")
            .param("runId", seed.runId()).query(Long.class).list();
    long findingId = findingIds.get(0);

    projects.deleteById(seed.projectId());
    projects.flush();

    assertThat(jdbc.sql("SELECT count(*) FROM finding WHERE run_id = :runId")
            .param("runId", seed.runId()).query(Long.class).single())
        .isZero();
    assertThat(jdbc.sql("SELECT count(*) FROM finding_anchor WHERE finding_id = :id")
            .param("id", findingId).query(Long.class).single())
        .isZero();
    assertThat(jdbc.sql("SELECT count(*) FROM finding_evidence WHERE finding_id = :id")
            .param("id", findingId).query(Long.class).single())
        .isZero();
  }

  @Test
  void publicationRollsBackFindingWhenEvidenceReferenceIsMissing() throws Exception {
    Seed seed = seed();
    String factsJson = factsJson();
    FactsArtifact facts = objectMapper.readValue(factsJson, FactsArtifact.class);
    ModelArtifact model = correlationService.correlate(facts);
    ModelFinding badFinding =
        new ModelFinding(
            "finding:TEST-001:0123456789abcdef01234567",
            "TEST-001",
            "1",
            "risk_pattern",
            "high",
            "Título",
            "Resumo",
            new ModelFinding.Anchors(
                List.of(model.nodes().get(0).key()), List.of(), List.of()),
            List.of("ev-missing"),
            List.of("Premissa"),
            List.of("Verificar"),
            new ModelFinding.Recommendation("Ação", "Benefício", List.of("Risco")),
            List.of("Refutação"),
            Map.of("input", "valor"));
    ModelArtifact broken =
        new ModelArtifact(
            model.modelVersion(),
            model.nodes(),
            model.edges(),
            model.flows(),
            List.of(badFinding),
            model.evidence(),
            model.diagnostics(),
            model.coverage());
    ArtifactStorage.StoredArtifact stored =
        storage.storeFacts(
            seed.runId(), facts.workerId(), facts.workerVersion(), facts.factsVersion(), factsJson);
    Map<String, Object> versions = new TreeMap<>();
    versions.put("modelVersion", "v0");

    String error = publicationService.publish(seed.runId(), broken, stored, versions);

    assertThat(error).isEqualTo("PUBLICATION_FAILED");
    assertNoModelRows(seed.runId());
    assertThat(jdbc.sql("SELECT count(*) FROM finding WHERE run_id = :runId")
            .param("runId", seed.runId()).query(Long.class).single())
        .isZero();
    assertThat(jdbc.sql(
            "SELECT count(*) FROM finding_anchor a JOIN finding f ON f.id = a.finding_id WHERE f.run_id = :runId")
        .param("runId", seed.runId()).query(Long.class).single())
        .isZero();
    assertThat(jdbc.sql(
            "SELECT count(*) FROM finding_evidence fe JOIN finding f ON f.id = fe.finding_id WHERE f.run_id = :runId")
        .param("runId", seed.runId()).query(Long.class).single())
        .isZero();
    storage.deleteArtifact(stored.relPath());
  }

  @Test
  void pipelineMarksRunFailedAndLeavesNoModelForInvalidFactsOrArtifactConflict() throws Exception {
    Seed invalid = seed();
    PipelineResult invalidResult = pipeline.run(invalid.runId(), "{\"factsVersion\":\"v9\"}");
    assertThat(invalidResult.success()).isFalse();
    assertThat(invalidResult.errorCode()).isEqualTo("FACTS_INVALID");
    AnalysisRun failed = runs.findById(invalid.runId()).orElseThrow();
    assertThat(failed.status).isEqualTo("failed");
    assertThat(failed.stage).isEqualTo("failed");
    assertThat(failed.errorCode).isEqualTo("FACTS_INVALID");
    assertThat(failed.errorMessage).isNotBlank();
    assertNoModelRows(invalid.runId());
    assertNoArtifactRows(invalid.runId());
    assertThat(coverages.findById(invalid.runId())).isEmpty();

    Seed malformedJson = seed();
    PipelineResult malformed = pipeline.run(malformedJson.runId(), "not-json");
    assertThat(malformed.success()).isFalse();
    assertThat(malformed.errorCode()).isEqualTo("FACTS_INVALID");
    assertNoModelRows(malformedJson.runId());

    Seed conflict = seed();
    String factsJson = factsJson();
    FactsArtifact conflictFacts = objectMapper.readValue(factsJson, FactsArtifact.class);
    storage.storeFacts(
        conflict.runId(),
        conflictFacts.workerId(),
        conflictFacts.workerVersion(),
        conflictFacts.factsVersion(),
        factsJson);
    PipelineResult conflictResult = pipeline.run(conflict.runId(), factsJson);
    assertThat(conflictResult.success()).isFalse();
    assertThat(conflictResult.errorCode()).isEqualTo("ARTIFACT_EXISTS");
    AnalysisRun conflictRun = runs.findById(conflict.runId()).orElseThrow();
    assertThat(conflictRun.status).isEqualTo("failed");
    assertThat(conflictRun.errorCode).isEqualTo("ARTIFACT_EXISTS");
    assertNoModelRows(conflict.runId());
    assertNoArtifactRows(conflict.runId());
    assertThat(storage.root().resolve("runs/" + conflict.runId() + "/facts/java-analyzer-0.1.0.json"))
        .exists();

    Seed tooLarge = seed();
    PipelineResult nullFacts = pipeline.run(tooLarge.runId(), null);
    assertThat(nullFacts.success()).isFalse();
    assertThat(nullFacts.errorCode()).isEqualTo("ARTIFACT_TOO_LARGE");
    assertThat(runs.findById(tooLarge.runId()).orElseThrow().errorCode)
        .isEqualTo("ARTIFACT_TOO_LARGE");
  }

  @Test
  void publicationRollsBackModelAndMarksRunFailedWhenWriteFailsMidTransaction() throws Exception {
    Seed seed = seed();
    FactsArtifact facts = objectMapper.readValue(factsJson(), FactsArtifact.class);
    ModelArtifact model = correlationService.correlate(facts);
    ArtifactStorage.StoredArtifact stored =
        storage.storeFacts(
            seed.runId(), facts.workerId(), facts.workerVersion(), facts.factsVersion(), factsJson());
    List<ModelEdge> duplicatedEdges = new ArrayList<>(model.edges());
    duplicatedEdges.add(model.edges().get(0));
    ModelArtifact broken =
        new ModelArtifact(
            model.modelVersion(),
            model.nodes(),
            duplicatedEdges,
            model.flows(),
            model.findings(),
            model.evidence(),
            model.diagnostics(),
            model.coverage());
    Map<String, Object> versions = new TreeMap<>();
    versions.put("modelVersion", "v0");

    String error = publicationService.publish(seed.runId(), broken, stored, versions);

    assertThat(error).isEqualTo("PUBLICATION_FAILED");
    AnalysisRun run = runs.findById(seed.runId()).orElseThrow();
    assertThat(run.status).isEqualTo("failed");
    assertThat(run.errorCode).isEqualTo("PUBLICATION_FAILED");
    assertThat(run.errorMessage).isNotBlank();
    assertNoModelRows(seed.runId());
    assertNoArtifactRows(seed.runId());
    assertThat(coverages.findById(seed.runId())).isEmpty();
    storage.deleteArtifact(stored.relPath());
  }

  @Test
  void publicationAbortsAndMarksCancelledWhenCancelWasRequested() throws Exception {
    Seed seed = seed();
    String factsJson = factsJson();
    FactsArtifact facts = objectMapper.readValue(factsJson, FactsArtifact.class);
    ModelArtifact model = correlationService.correlate(facts);
    ArtifactStorage.StoredArtifact stored =
        storage.storeFacts(
            seed.runId(), facts.workerId(), facts.workerVersion(), facts.factsVersion(), factsJson);
    AnalysisRun running = runs.findById(seed.runId()).orElseThrow();
    running.status = "running";
    running.stage = "publishing";
    running.cancelRequestedAt = Instant.now();
    running.heartbeatAt = Instant.now();
    runs.save(running);
    Map<String, Object> versions = new TreeMap<>();
    versions.put("modelVersion", "v0");

    String error = publicationService.publish(seed.runId(), model, stored, versions);

    assertThat(error).isEqualTo("RUN_CANCELLED");
    AnalysisRun cancelled = runs.findById(seed.runId()).orElseThrow();
    assertThat(cancelled.status).isEqualTo("cancelled");
    assertThat(cancelled.stage).isEqualTo("cancelled");
    assertThat(cancelled.errorCode).isNull();
    assertThat(cancelled.errorMessage).isNull();
    assertThat(cancelled.finishedAt).isNotNull();
    assertThat(cancelled.cancelRequestedAt).isNotNull();
    assertNoModelRows(seed.runId());
    assertNoArtifactRows(seed.runId());
    assertThat(coverages.findById(seed.runId())).isEmpty();

    publicationService.markFailed(seed.runId(), "PIPELINE_FAILED", "não deve sobrescrever");
    AnalysisRun stillCancelled = runs.findById(seed.runId()).orElseThrow();
    assertThat(stillCancelled.status).isEqualTo("cancelled");
    assertThat(stillCancelled.errorCode).isNull();
    storage.deleteArtifact(stored.relPath());
  }

  @Test
  void deletingProjectCascadesSnapshotsRunsArtifactsAndModelRows() throws Exception {
    Seed seed = seed();
    assertThat(pipeline.run(seed.runId(), factsJson()).success()).isTrue();
    assertThat(queries.countNodes(seed.runId())).isEqualTo(14);

    projects.deleteById(seed.projectId());
    projects.flush();

    assertThat(projects.findById(seed.projectId())).isEmpty();
    assertThat(snapshots.findById(seed.snapshotId())).isEmpty();
    assertThat(runs.findById(seed.runId())).isEmpty();
    assertThat(artifacts.findByRunIdOrderByKindAscProducerIdAsc(seed.runId())).isEmpty();
    assertThat(queries.countNodes(seed.runId())).isZero();
    assertThat(queries.countEdges(seed.runId())).isZero();
    assertThat(queries.countFlows(seed.runId())).isZero();
    assertThat(queries.countEvidence(seed.runId())).isZero();
  }

  private void assertNoModelRows(UUID runId) {
    assertThat(jdbc.sql("SELECT count(*) FROM finding WHERE run_id = :runId")
            .param("runId", runId).query(Long.class).single())
        .isZero();
    assertThat(queries.countNodes(runId)).isZero();
    assertThat(queries.countEdges(runId)).isZero();
    assertThat(queries.countEvidence(runId)).isZero();
    assertThat(queries.countFlows(runId)).isZero();
    assertThat(queries.countDiagnostics(runId)).isZero();
  }

  private void assertNoArtifactRows(UUID runId) {
    assertThat(artifacts.findByRunIdOrderByKindAscProducerIdAsc(runId)).isEmpty();
  }

  private Seed seed() {
    Instant now = Instant.now();
    UUID userId = UUID.randomUUID();
    UUID projectId = UUID.randomUUID();
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    users.save(new AppUser(userId, "owner-" + userId + "@example.com", "Owner", now));
    projects.save(new Project(projectId, userId, "Shop", now));
    snapshots.save(
        new Snapshot(
            snapshotId,
            projectId,
            "zip",
            "fixture:shop",
            "content-" + snapshotId,
            "hash-" + snapshotId,
            "ready",
            "snapshots/" + snapshotId,
            now,
            now));
    runs.save(new AnalysisRun(runId, snapshotId, now));
    return new Seed(projectId, snapshotId, runId);
  }

  private static String factsJson() throws Exception {
    return Files.readString(Path.of("src/test/resources/fixtures/facts/backend-fixture.json"));
  }

  private static String multiBackendFactsJson() throws Exception {
    return Files.readString(
        Path.of("src/test/resources/fixtures/facts/backend-multi-fixture.json"));
  }

  private static String frontendFactsJson() throws Exception {
    return Files.readString(Path.of("src/test/resources/fixtures/facts/frontend-fixture.json"));
  }

  private record Seed(UUID projectId, UUID snapshotId, UUID runId) {}


}
