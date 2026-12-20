package com.mirante.correlation;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.contract.SchemaCheck;
import com.mirante.flow.FlowBuilder;
import com.mirante.model.ModelArtifact;
import com.mirante.model.ModelEdge;
import com.mirante.model.ModelFlow;
import com.mirante.model.ModelFlowStep;
import com.mirante.model.ModelNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ModelCorrelationTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private final ModelCorrelationService service =
      new ModelCorrelationService(new FlowBuilder());

  @Test
  void fixtureFactsAndCorrelatedModelValidateAgainstContracts() throws Exception {
    String factsJson =
        Files.readString(Path.of("src/test/resources/fixtures/facts/backend-fixture.json"));
    assertThat(SchemaCheck.facts().validate(MAPPER.readTree(factsJson))).isEmpty();

    FactsArtifact facts = MAPPER.readValue(factsJson, FactsArtifact.class);
    ModelArtifact model = service.correlate(facts);

    String modelJson = MAPPER.writeValueAsString(model);
    assertThat(SchemaCheck.model().validate(MAPPER.readTree(modelJson))).isEmpty();
    assertThat(MAPPER.writeValueAsString(service.correlate(facts))).isEqualTo(modelJson);
    assertThat(model.modelVersion()).isEqualTo("v0");
    assertThat(model.findings()).isEmpty();
    assertThat(model.nodes()).hasSize(14);
    assertThat(model.edges()).hasSize(10);
    assertThat(model.flows()).hasSize(1);
    assertThat(model.diagnostics()).isEmpty();
  }

  @Test
  void buildsLayersEvidenceAndCoverage() throws Exception {
    ModelArtifact model = correlateFixture();
    Map<String, ModelNode> nodes = new TreeMap<>();
    for (ModelNode node : model.nodes()) nodes.put(node.key(), node);

    assertThat(nodes.get("module:maven:com.example:shop").layer()).isEqualTo("backend.module");
    assertThat(nodes.get("type:java:com.example.shop.web.OrderController").layer())
        .isEqualTo("backend.controller");
    assertThat(nodes.get("function:java:com.example.shop.web.OrderController#create(OrderRequest)").layer())
        .isEqualTo("backend.controller");
    assertThat(nodes.get("type:java:com.example.shop.service.OrderService").layer())
        .isEqualTo("backend.service");
    assertThat(nodes.get("type:java:com.example.shop.repository.OrderRepository").layer())
        .isEqualTo("backend.repository");
    assertThat(nodes.get("type:java:com.example.shop.domain.Order").layer())
        .isEqualTo("backend.entity");
    assertThat(nodes.get("endpoint:http:POST:/api/orders").layer()).isEqualTo("backend.endpoint");
    assertThat(nodes.get("table:postgres:public.orders").layer()).isEqualTo("backend.table");
    assertThat(nodes.get("external_service:http:https://payments.example.com").layer())
        .isEqualTo("external");
    assertThat(nodes.get("unresolved:java:dynamic:0123456789abcdef").layer()).isEqualTo("unresolved");

    assertThat(model.evidence()).isNotEmpty();
    List<String> evidenceIds = model.evidence().stream().map(e -> e.id()).toList();
    assertThat(evidenceIds).isSorted().doesNotHaveDuplicates().allMatch(id -> id.startsWith("ev-"));
    assertThat(model.evidence())
        .allSatisfy(
            evidence -> {
              assertThat(evidence.producerType()).isEqualTo("adapter");
              assertThat(evidence.producerId()).isEqualTo("java-analyzer");
              assertThat(evidence.producerVersion()).isEqualTo("0.1.0");
            });
    for (ModelNode node : model.nodes()) {
      assertThat(node.evidenceIds()).isNotEmpty().isSorted();
      assertThat(evidenceIds).containsAll(node.evidenceIds());
    }
    for (ModelEdge edge : model.edges()) {
      assertThat(edge.evidenceIds()).isNotEmpty().isSorted();
      assertThat(evidenceIds).containsAll(edge.evidenceIds());
    }

    Map<String, Integer> metrics = model.coverage().metrics();
    assertThat(metrics)
        .containsEntry("worker.java.call_sites", 4)
        .containsEntry("worker.java.calls_resolved", 2)
        .containsEntry("worker.java.calls_inferred", 1)
        .containsEntry("worker.java.calls_unresolved", 1)
        .containsEntry("worker.java.writes", 1)
        .containsEntry("model.nodes", 14)
        .containsEntry("model.edges", 10)
        .containsEntry("model.flows", 1)
        .containsEntry("model.flow_steps", 8)
        .containsEntry("model.unresolved_nodes", 1)
        .containsEntry("model.findings", 0)
        .containsEntry("model.diagnostics", 0)
        .containsEntry("correlation.interface_dispatch_edges", 1);
  }

  @Test
  void derivesInterfaceDispatchWithEvidenceAndDeterministicKey() throws Exception {
    ModelArtifact model = correlateFixture();
    ModelEdge dispatch =
        model.edges().stream()
            .filter(edge -> "interface-dispatch".equals(edge.heuristicId()))
            .findFirst()
            .orElseThrow();
    assertThat(dispatch.fromKey())
        .isEqualTo("function:java:com.example.shop.service.OrderService#place(Order)");
    assertThat(dispatch.toKey())
        .isEqualTo("function:java:com.example.shop.service.OrderServiceImpl#place(Order)");
    assertThat(dispatch.kind()).isEqualTo("calls");
    assertThat(dispatch.derivation()).isEqualTo("inferred");
    assertThat(dispatch.confidence()).isEqualTo("medium");
    assertThat(dispatch.heuristicId()).isEqualTo("interface-dispatch");
    assertThat(dispatch.heuristicVersion()).isEqualTo("1");
    assertThat(dispatch.discriminator()).isEqualTo("interface-dispatch");
    assertThat(dispatch.attributes()).containsEntry("dispatch", "interface");
    assertThat(dispatch.key()).startsWith("edge:calls:dispatch:");
    assertThat(dispatch.evidenceIds()).isNotEmpty().isSorted();
    assertThat(model.edges().stream().filter(e -> e.key().equals(dispatch.key())).count()).isEqualTo(1);
  }

  @Test
  void buildsBackendFlowWithPrimaryPathBranchesAndExternalUnresolvedLeaves() throws Exception {
    ModelArtifact model = correlateFixture();
    ModelFlow flow = model.flows().get(0);
    assertThat(flow.scope()).isEqualTo("backend");
    assertThat(flow.builderVersion()).isEqualTo("1");
    assertThat(flow.entryNodeKey()).isEqualTo("endpoint:http:POST:/api/orders");
    assertThat(flow.truncated()).isFalse();
    assertThat(flow.key()).startsWith("flow:backend:");
    assertThat(flow.key()).hasSize("flow:backend:".length() + 24);
    assertThat(flow.steps())
        .extracting(ModelFlowStep::stepKey)
        .containsExactly("s0", "s1", "s2", "s3", "s4", "s5", "s6", "s7");
    assertThat(flow.steps())
        .extracting(ModelFlowStep::nodeKey)
        .containsExactly(
            "endpoint:http:POST:/api/orders",
            "function:java:com.example.shop.web.OrderController#create(OrderRequest)",
            "function:java:com.example.shop.service.OrderService#place(Order)",
            "function:java:com.example.shop.service.OrderServiceImpl#place(Order)",
            "function:java:com.example.shop.repository.OrderRepository#save(Order)",
            "table:postgres:public.orders",
            "unresolved:java:dynamic:0123456789abcdef",
            "external_service:http:https://payments.example.com");
    assertThat(flow.steps())
        .extracting(ModelFlowStep::isPrimary)
        .containsExactly(true, true, true, true, true, true, false, false);
    assertThat(flow.steps().get(0).parentStepKey()).isNull();
    assertThat(flow.steps().get(0).viaEdgeKey()).isNull();
    assertThat(flow.steps().get(1).parentStepKey()).isEqualTo("s0");
    assertThat(flow.steps().get(1).viaEdgeKey()).startsWith("edge:handled_by:");
    assertThat(flow.steps().get(2).parentStepKey()).isEqualTo("s1");
    assertThat(flow.steps().get(3).parentStepKey()).isEqualTo("s2");
    assertThat(flow.steps().get(3).viaEdgeKey()).startsWith("edge:calls:dispatch:");
    assertThat(flow.steps().get(4).depth()).isEqualTo(4);
    assertThat(flow.steps().get(5).depth()).isEqualTo(5);
    assertThat(flow.steps().get(5).viaEdgeKey()).startsWith("edge:writes:");
    assertThat(flow.steps().get(6).parentStepKey()).isEqualTo("s3");
    assertThat(flow.steps().get(6).branchIndex()).isEqualTo(1);
    assertThat(flow.steps().get(7).parentStepKey()).isEqualTo("s3");
    assertThat(flow.steps().get(7).branchIndex()).isEqualTo(2);
    assertThat(flow.steps())
        .allSatisfy(step -> assertThat(step.cycleTargetStepKey()).isNull());
  }

  @Test
  void mapsFactsDiagnosticsWithWorkerProducer() throws Exception {
    FactsArtifact facts = loadFixture();
    FactsArtifact withDiagnostic =
        new FactsArtifact(
            facts.factsVersion(),
            facts.workerId(),
            facts.workerVersion(),
            facts.language(),
            facts.nodes(),
            facts.edges(),
            facts.httpCalls(),
            List.of(
                new FactsArtifact.Diagnostic(
                    "CALL_AMBIGUOUS",
                    "warning",
                    "Chamada ambígua",
                    "src/X.java",
                    3,
                    2,
                    3,
                    8,
                    Map.of("arity", 1))),
            facts.coverage());
    ModelArtifact model = service.correlate(withDiagnostic);
    assertThat(model.diagnostics()).hasSize(1);
    assertThat(model.diagnostics().get(0).code()).isEqualTo("CALL_AMBIGUOUS");
    assertThat(model.diagnostics().get(0).producerId()).isEqualTo("java-analyzer");
    assertThat(model.diagnostics().get(0).producerVersion()).isEqualTo("0.1.0");
    assertThat(model.coverage().metrics()).containsEntry("model.diagnostics", 1);
  }

  @Test
  void goldenModelMatchesVersionedFixture() throws Exception {
    ModelArtifact model = correlateFixture();
    String actual = MAPPER.writeValueAsString(model);
    String golden =
        Files.readString(Path.of("src/test/resources/fixtures/golden/backend-model.json"));
    assertThat(MAPPER.readTree(actual)).isEqualTo(MAPPER.readTree(golden));
  }

  private ModelArtifact correlateFixture() throws Exception {
    return service.correlate(loadFixture());
  }

  private static FactsArtifact loadFixture() throws Exception {
    return MAPPER.readValue(
        Files.readString(Path.of("src/test/resources/fixtures/facts/backend-fixture.json")),
        FactsArtifact.class);
  }
}
