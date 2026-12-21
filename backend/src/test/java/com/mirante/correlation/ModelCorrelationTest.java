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
        .containsEntry("correlation.interface_dispatch_edges", 1)
        .containsEntry("correlation.http_calls", 0)
        .containsEntry("correlation.http_calls_linked", 0)
        .containsEntry("correlation.http_calls_ambiguous", 0)
        .containsEntry("correlation.http_calls_unlinked", 0);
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
    assertThat(flow.builderVersion()).isEqualTo("2");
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
  void correlatesMultiFactsWithFrontendLayersHttpBindingDiagnosticsAndE2eFlows() throws Exception {
    FactsArtifact backend = loadFacts("backend-multi-fixture.json");
    FactsArtifact frontend = loadFacts("frontend-fixture.json");
    assertThat(
            SchemaCheck.facts()
                .validate(
                    MAPPER.readTree(
                        Files.readString(
                            Path.of(
                                "src/test/resources/fixtures/facts/backend-multi-fixture.json")))))
        .isEmpty();
    assertThat(
            SchemaCheck.facts()
                .validate(
                    MAPPER.readTree(
                        Files.readString(
                            Path.of(
                                "src/test/resources/fixtures/facts/frontend-fixture.json")))))
        .isEmpty();

    ModelArtifact model = service.correlate(List.of(frontend, backend));
    ModelArtifact reversed = service.correlate(List.of(backend, frontend));
    assertThat(MAPPER.writeValueAsString(reversed)).isEqualTo(MAPPER.writeValueAsString(model));
    assertThat(
            SchemaCheck.model()
                .validate(MAPPER.readTree(MAPPER.writeValueAsString(model))))
        .isEmpty();

    Map<String, ModelNode> nodes = new TreeMap<>();
    for (ModelNode node : model.nodes()) nodes.put(node.key(), node);
    String frontendModule = "module:frontend:shop-web";
    String orderCard = "ui_component:ts:frontend/src/components/OrderCard.tsx#OrderCard";
    String button = "ui_component:ts:frontend/src/components/Button.tsx#Button";
    String useOrders = "function:ts:frontend/src/hooks/useOrders.ts#useOrders";
    String formatLabel = "function:ts:frontend/src/lib/format.ts#formatLabel";
    List<String> frontendEvidenceProducers =
        model.evidence().stream()
            .filter(e -> "ts-analyzer".equals(e.producerId()))
            .map(e -> e.producerVersion())
            .distinct()
            .toList();
    assertThat(frontendEvidenceProducers).containsExactly("0.1.0");
    assertThat(nodes.get(frontendModule).layer()).isEqualTo("frontend.module");
    assertThat(nodes.get(orderCard).layer()).isEqualTo("frontend.ui");
    assertThat(nodes.get(button).layer()).isEqualTo("frontend.ui");
    assertThat(nodes.get(useOrders).layer()).isEqualTo("frontend.hook");
    assertThat(nodes.get(formatLabel).layer()).isEqualTo("frontend.other");

    ModelEdge renders =
        model.edges().stream()
            .filter(edge -> "renders".equals(edge.kind()))
            .findFirst()
            .orElseThrow();
    assertThat(renders.fromKey()).isEqualTo(orderCard);
    assertThat(renders.toKey()).isEqualTo(button);
    assertThat(renders.derivation()).isEqualTo("resolved");

    List<ModelEdge> httpEdges =
        model.edges().stream().filter(edge -> "http_calls".equals(edge.kind())).toList();
    assertThat(httpEdges).hasSize(6);
    assertThat(httpEdges).allSatisfy(edge -> assertThat(edge.key()).startsWith("edge:http_calls:"));
    assertThat(httpEdges)
        .allSatisfy(
            edge -> {
              assertThat(edge.evidenceIds()).isNotEmpty().isSorted();
              assertThat(edge.attributes())
                  .containsKeys("httpMethod", "urlTemplate", "urlKind", "matchKind");
            });

    ModelEdge literal =
        httpEdge(httpEdges, useOrders, "endpoint:http:POST:/api/orders", "POST /api/orders");
    assertThat(literal.derivation()).isEqualTo("inferred");
    assertThat(literal.confidence()).isEqualTo("high");
    assertThat(literal.heuristicId()).isEqualTo("http-call-binding");
    assertThat(literal.heuristicVersion()).isEqualTo("1");
    assertThat(literal.attributes())
        .containsEntry("httpMethod", "POST")
        .containsEntry("urlTemplate", "/api/orders")
        .containsEntry("urlKind", "literal")
        .containsEntry("matchKind", "literal");

    ModelEdge template =
        httpEdge(
            httpEdges,
            orderCard,
            "endpoint:http:GET:/api/orders/{id}",
            "GET /api/orders/{}");
    assertThat(template.derivation()).isEqualTo("inferred");
    assertThat(template.confidence()).isEqualTo("medium");
    assertThat(template.attributes()).containsEntry("matchKind", "template");

    ModelEdge ambiguousGet =
        httpEdge(
            httpEdges, orderCard, "endpoint:http:GET:/api/orders", "REQUEST /api/orders");
    ModelEdge ambiguousPost =
        httpEdge(
            httpEdges, orderCard, "endpoint:http:POST:/api/orders", "REQUEST /api/orders");
    assertThat(ambiguousGet.derivation()).isEqualTo("inferred");
    assertThat(ambiguousGet.confidence()).isEqualTo("low");
    assertThat(ambiguousGet.attributes())
        .containsEntry("httpMethod", "REQUEST")
        .containsEntry("matchKind", "ambiguous");
    assertThat(ambiguousPost.derivation()).isEqualTo("inferred");
    assertThat(ambiguousPost.confidence()).isEqualTo("low");
    assertThat(ambiguousPost.attributes()).containsEntry("matchKind", "ambiguous");

    ModelNode unresolvedMissing =
        nodes.values().stream()
            .filter(node -> "unresolved".equals(node.kind()))
            .filter(node -> "GET /api/missing".equals(node.metadata().get("hint")))
            .findFirst()
            .orElseThrow();
    ModelNode unresolvedDynamic =
        nodes.values().stream()
            .filter(node -> "unresolved".equals(node.kind()))
            .filter(node -> "GET <dynamic>".equals(node.metadata().get("hint")))
            .findFirst()
            .orElseThrow();
    assertThat(unresolvedMissing.key()).startsWith("unresolved:http:symbol_not_found:");
    assertThat(unresolvedMissing.layer()).isEqualTo("unresolved");
    assertThat(unresolvedMissing.language()).isEqualTo("typescript");
    assertThat(unresolvedMissing.metadata())
        .containsEntry("reason", "symbol_not_found")
        .containsEntry("expectedKind", "endpoint");
    assertThat(unresolvedMissing.evidenceIds()).isNotEmpty().isSorted();
    assertThat(unresolvedDynamic.key()).startsWith("unresolved:http:dynamic:");
    assertThat(unresolvedDynamic.metadata()).containsEntry("reason", "dynamic");
    ModelEdge missingEdge =
        httpEdge(httpEdges, orderCard, unresolvedMissing.key(), "GET /api/missing");
    assertThat(missingEdge.derivation()).isEqualTo("direct");
    assertThat(missingEdge.confidence()).isNull();
    assertThat(missingEdge.attributes()).containsEntry("matchKind", "unlinked");
    ModelEdge dynamicEdge =
        httpEdge(httpEdges, orderCard, unresolvedDynamic.key(), "GET <dynamic>");
    assertThat(dynamicEdge.derivation()).isEqualTo("direct");
    assertThat(dynamicEdge.attributes())
        .containsEntry("urlTemplate", "<dynamic>")
        .containsEntry("urlKind", "dynamic")
        .containsEntry("matchKind", "unlinked");

    List<String> diagnosticCodes = model.diagnostics().stream().map(d -> d.code()).toList();
    assertThat(diagnosticCodes)
        .contains("HTTP_CALL_DYNAMIC_URL", "HTTP_CALL_AMBIGUOUS", "HTTP_CALL_UNLINKED");
    assertThat(model.diagnostics())
        .filteredOn(d -> "correlator".equals(d.producerId()))
        .hasSize(3)
        .allSatisfy(
            d -> {
              assertThat(d.producerVersion()).isEqualTo("2");
              assertThat(d.path()).startsWith("frontend/");
              assertThat(d.startLine()).isNotNull();
            });
    assertThat(model.diagnostics())
        .filteredOn(d -> "HTTP_CALL_UNLINKED".equals(d.code()))
        .hasSize(2);
    assertThat(model.diagnostics())
        .filteredOn(d -> "HTTP_CALL_AMBIGUOUS".equals(d.code()))
        .hasSize(1);
    assertThat(model.diagnostics())
        .anySatisfy(
            d -> {
              assertThat(d.code()).isEqualTo("HTTP_CALL_DYNAMIC_URL");
              assertThat(d.producerId()).isEqualTo("ts-analyzer");
              assertThat(d.producerVersion()).isEqualTo("0.1.0");
            });
    assertThat(model.coverage().metrics())
        .containsEntry("worker.java.call_sites", 4)
        .containsEntry("worker.typescript.http_calls", 5)
        .containsEntry("worker.typescript.ui_components", 2)
        .containsEntry("correlation.http_calls", 5)
        .containsEntry("correlation.http_calls_linked", 2)
        .containsEntry("correlation.http_calls_ambiguous", 1)
        .containsEntry("correlation.http_calls_unlinked", 2)
        .containsEntry("model.edges.http_calls", 6)
        .containsEntry("model.edges.renders", 1)
        .containsEntry("model.nodes.unresolved", 3)
        .containsEntry("model.unresolved_nodes", 3);

    List<ModelFlow> backendFlows =
        model.flows().stream().filter(flow -> "backend".equals(flow.scope())).toList();
    List<ModelFlow> e2eFlows =
        model.flows().stream().filter(flow -> "e2e".equals(flow.scope())).toList();
    assertThat(backendFlows).hasSize(3);
    assertThat(e2eFlows).hasSize(2);
    assertThat(model.flows())
        .allSatisfy(flow -> assertThat(flow.builderVersion()).isEqualTo("2"));
    ModelFlow orderCardFlow =
        e2eFlows.stream()
            .filter(flow -> orderCard.equals(flow.entryNodeKey()))
            .findFirst()
            .orElseThrow();
    assertThat(orderCardFlow.key()).startsWith("flow:e2e:").hasSize("flow:e2e:".length() + 24);
    assertThat(orderCardFlow.steps().get(0).nodeKey()).isEqualTo(orderCard);
    assertThat(orderCardFlow.steps().get(0).parentStepKey()).isNull();
    assertThat(orderCardFlow.steps().get(0).viaEdgeKey()).isNull();
    assertThat(orderCardFlow.steps())
        .extracting(ModelFlowStep::nodeKey)
        .contains(
            unresolvedMissing.key(),
            unresolvedDynamic.key(),
            "endpoint:http:GET:/api/orders",
            "endpoint:http:GET:/api/orders/{id}",
            "endpoint:http:POST:/api/orders");
    assertThat(
            orderCardFlow.steps().stream()
                .filter(
                    step ->
                        unresolvedMissing.key().equals(step.nodeKey())
                            || unresolvedDynamic.key().equals(step.nodeKey()))
                .toList())
        .allSatisfy(
            step -> {
              assertThat(step.isPrimary()).isFalse();
              assertThat(step.cycleTargetStepKey()).isNull();
            });
    ModelFlow hookFlow =
        e2eFlows.stream()
            .filter(flow -> useOrders.equals(flow.entryNodeKey()))
            .findFirst()
            .orElseThrow();
    assertThat(hookFlow.steps().get(0).nodeKey()).isEqualTo(useOrders);
    assertThat(hookFlow.steps().get(1).nodeKey()).isEqualTo("endpoint:http:POST:/api/orders");
    assertThat(hookFlow.steps().get(1).isPrimary()).isTrue();
    assertThat(hookFlow.truncated()).isFalse();
  }


  @Test
  void registersRuleFactsEvidenceInModelEvidenceRegistry() throws Exception {
    FactsArtifact facts = loadFixture();
    String functionKey = "function:java:com.example.shop.service.OrderServiceImpl#place(Order)";
    String typeKey = "type:java:com.example.shop.domain.Order";
    FactsArtifact.Evidence code =
        new FactsArtifact.Evidence(
            "src/main/java/com/example/shop/service/OrderServiceImpl.java",
            77,
            5,
            77,
            30,
            "code",
            null);
    FactsArtifact.Evidence config =
        new FactsArtifact.Evidence(
            "src/main/resources/application.yml", 4, 1, 4, 22, "config", null);
    FactsArtifact.RuleFacts ruleFacts =
        new FactsArtifact.RuleFacts(
            List.of(new FactsArtifact.FunctionRule(functionKey, "Order", false, true, false, false)),
            List.of(new FactsArtifact.LoopRule("loop:abcdef0123456789", functionKey, "for", true, code)),
            List.of(
                new FactsArtifact.CallSiteRule(
                    functionKey,
                    functionKey,
                    "calls",
                    "resolved",
                    null,
                    null,
                    null,
                    0,
                    true,
                    "block:abcdef0123456789",
                    0,
                    List.of(),
                    List.of(),
                    List.of("loop:abcdef0123456789"),
                    code)),
            List.of(
                new FactsArtifact.AssociationRule(
                    typeKey,
                    "com.example.shop.domain.Order",
                    "items",
                    "OrderItem",
                    "OneToMany",
                    "LAZY",
                    false,
                    code)),
            List.of(
                new FactsArtifact.AssociationAccessRule(
                    functionKey,
                    typeKey,
                    "items",
                    "LAZY",
                    List.of("loop:abcdef0123456789"),
                    code)),
            List.of(
                new FactsArtifact.RepositoryQueryRule(
                    functionKey, List.of("pageable"), true, false, code)),
            List.of(new FactsArtifact.ConfigRule("spring.jpa.open-in-view", "true", config)));
    FactsArtifact withRules =
        new FactsArtifact(
            facts.factsVersion(),
            facts.workerId(),
            facts.workerVersion(),
            facts.language(),
            facts.nodes(),
            facts.edges(),
            facts.httpCalls(),
            facts.diagnostics(),
            facts.coverage(),
            ruleFacts);
    ModelArtifact model = service.correlate(withRules);
    assertThat(model.evidence())
        .anySatisfy(
            evidence -> {
              assertThat(evidence.path())
                  .isEqualTo("src/main/resources/application.yml");
              assertThat(evidence.startLine()).isEqualTo(4);
              assertThat(evidence.sourceType()).isEqualTo("config");
              assertThat(evidence.producerType()).isEqualTo("adapter");
              assertThat(evidence.producerId()).isEqualTo("java-analyzer");
            });
    assertThat(model.evidence())
        .anySatisfy(
            evidence -> {
              assertThat(evidence.path())
                  .isEqualTo("src/main/java/com/example/shop/service/OrderServiceImpl.java");
              assertThat(evidence.startLine()).isEqualTo(77);
              assertThat(evidence.sourceType()).isEqualTo("code");
            });
  }

  @Test
  void goldenModelMatchesVersionedFixture() throws Exception {
    ModelArtifact model = correlateFixture();
    String actual = MAPPER.writeValueAsString(model);
    String golden =
        Files.readString(Path.of("src/test/resources/fixtures/golden/backend-model.json"));
    assertThat(MAPPER.readTree(actual)).isEqualTo(MAPPER.readTree(golden));
  }

  @Test
  void multiStackGoldenMatchesVersionedFixture() throws Exception {
    ModelArtifact model =
        service.correlate(
            List.of(
                loadFacts("frontend-fixture.json"),
                loadFacts("backend-multi-fixture.json")));
    String actual = MAPPER.writeValueAsString(model);
    String golden =
        Files.readString(Path.of("src/test/resources/fixtures/golden/multi-model.json"));
    assertThat(MAPPER.readTree(actual)).isEqualTo(MAPPER.readTree(golden));
  }

  private ModelArtifact correlateFixture() throws Exception {
    return service.correlate(loadFixture());
  }

  private static FactsArtifact loadFixture() throws Exception {
    return loadFacts("backend-fixture.json");
  }

  private static FactsArtifact loadFacts(String filename) throws Exception {
    return MAPPER.readValue(
        Files.readString(Path.of("src/test/resources/fixtures/facts", filename)),
        FactsArtifact.class);
  }

  private static ModelEdge httpEdge(
      List<ModelEdge> edges, String fromKey, String toKey, String discriminator) {
    return edges.stream()
        .filter(
            edge ->
                fromKey.equals(edge.fromKey())
                    && toKey.equals(edge.toKey())
                    && discriminator.equals(edge.discriminator()))
        .findFirst()
        .orElseThrow();
  }
}
