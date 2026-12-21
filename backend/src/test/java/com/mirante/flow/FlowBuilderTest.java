package com.mirante.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mirante.correlation.CorrelationException;
import com.mirante.model.ModelEdge;
import com.mirante.model.ModelFlow;
import com.mirante.model.ModelFlowStep;
import com.mirante.model.ModelNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FlowBuilderTest {

  private final FlowBuilder builder = new FlowBuilder();

  @Test
  void buildsBranchesWithPrimaryPathAndDeterministicOrder() {
    List<ModelNode> nodes =
        List.of(
            node("endpoint:http:GET:/x", "endpoint", null),
            node("function:java:p.F", "function", null),
            node("function:java:p.A", "function", null),
            node("function:java:p.B", "function", null));
    List<ModelEdge> edges =
        List.of(
            edge("e-handle", "handled_by", "endpoint:http:GET:/x", "function:java:p.F", ""),
            edge("e-b", "calls", "function:java:p.F", "function:java:p.B", ""),
            edge("e-a", "calls", "function:java:p.F", "function:java:p.A", ""));
    FlowBuilder.FlowBuildResult result = builder.build(nodes, edges);
    assertThat(result.flows()).hasSize(1);
    ModelFlow flow = result.flows().get(0);
    assertThat(flow.builderVersion()).isEqualTo("2");
    assertThat(flow.truncated()).isFalse();
    assertThat(flow.steps()).hasSize(4);
    assertThat(flow.steps())
        .extracting(ModelFlowStep::nodeKey)
        .containsExactly(
            "endpoint:http:GET:/x", "function:java:p.F", "function:java:p.A", "function:java:p.B");
    assertThat(flow.steps())
        .extracting(ModelFlowStep::isPrimary)
        .containsExactly(true, true, true, false);
    assertThat(flow.steps().get(2).branchIndex()).isZero();
    assertThat(flow.steps().get(3).branchIndex()).isEqualTo(1);
    assertThat(flow.steps().get(2).parentStepKey()).isEqualTo("s1");
    assertThat(flow.steps().get(3).parentStepKey()).isEqualTo("s1");

    FlowBuilder.FlowBuildResult again = builder.build(nodes, edges);
    assertThat(again.flows()).isEqualTo(result.flows());
    assertThat(again.diagnostics()).isEqualTo(result.diagnostics());
  }

  @Test
  void marksCyclesWithCycleTargetStepWithoutRecursing() {
    List<ModelNode> nodes =
        List.of(
            node("endpoint:http:GET:/x", "endpoint", null),
            node("function:java:p.A", "function", null),
            node("function:java:p.B", "function", null));
    List<ModelEdge> edges =
        List.of(
            edge("e-handle", "handled_by", "endpoint:http:GET:/x", "function:java:p.A", ""),
            edge("e-ab", "calls", "function:java:p.A", "function:java:p.B", ""),
            edge("e-ba", "calls", "function:java:p.B", "function:java:p.A", ""));
    FlowBuilder.FlowBuildResult result = builder.build(nodes, edges);
    ModelFlow flow = result.flows().get(0);
    assertThat(flow.truncated()).isFalse();
    assertThat(flow.steps()).hasSize(4);
    ModelFlowStep cycle = flow.steps().get(3);
    assertThat(cycle.nodeKey()).isEqualTo("function:java:p.A");
    assertThat(cycle.viaEdgeKey()).isEqualTo("e-ba");
    assertThat(cycle.cycleTargetStepKey()).isEqualTo("s1");
    assertThat(cycle.parentStepKey()).isEqualTo("s2");
    assertThat(cycle.depth()).isEqualTo(3);
  }

  @Test
  void truncatesByDepthBudgetAndEmitsDiagnostic() {
    List<ModelNode> nodes = new ArrayList<>();
    List<ModelEdge> edges = new ArrayList<>();
    nodes.add(node("endpoint:http:GET:/deep", "endpoint", null));
    nodes.add(node("function:java:p.F0", "function", null));
    edges.add(edge("e-handle", "handled_by", "endpoint:http:GET:/deep", "function:java:p.F0", ""));
    int chain = 30;
    for (int i = 1; i <= chain; i++) {
      nodes.add(node("function:java:p.F" + i, "function", null));
      edges.add(
          edge(
              "e-" + i,
              "calls",
              "function:java:p.F" + (i - 1),
              "function:java:p.F" + i,
              ""));
    }
    FlowBuilder.FlowBuildResult result = builder.build(nodes, edges);
    ModelFlow flow = result.flows().get(0);
    assertThat(flow.truncated()).isTrue();
    assertThat(flow.steps()).hasSize(FlowBuilder.MAX_DEPTH + 1);
    assertThat(result.diagnostics()).hasSize(1);
    assertThat(result.diagnostics().get(0).code()).isEqualTo("FLOW_TRUNCATED");
    assertThat(result.diagnostics().get(0).producerId()).isEqualTo("flow-builder");
    assertThat(result.diagnostics().get(0).producerVersion()).isEqualTo("2");
    assertThat(result.diagnostics().get(0).details())
        .containsEntry("flowKey", flow.key())
        .containsEntry("entryNodeKey", "endpoint:http:GET:/deep")
        .containsEntry("maxDepth", FlowBuilder.MAX_DEPTH)
        .containsEntry("maxSteps", FlowBuilder.MAX_STEPS);
  }

  @Test
  void truncatesByStepBudget() {
    List<ModelNode> nodes = new ArrayList<>();
    List<ModelEdge> edges = new ArrayList<>();
    nodes.add(node("endpoint:http:GET:/wide", "endpoint", null));
    nodes.add(node("function:java:p.Root", "function", null));
    edges.add(edge("e-handle", "handled_by", "endpoint:http:GET:/wide", "function:java:p.Root", ""));
    for (int i = 0; i < 270; i++) {
      String key = "function:java:p.Leaf" + String.format("%03d", i);
      nodes.add(node(key, "function", null));
      edges.add(edge("e-" + i, "calls", "function:java:p.Root", key, ""));
    }
    FlowBuilder.FlowBuildResult result = builder.build(nodes, edges);
    ModelFlow flow = result.flows().get(0);
    assertThat(flow.truncated()).isTrue();
    assertThat(flow.steps()).hasSize(FlowBuilder.MAX_STEPS);
    assertThat(result.diagnostics()).hasSize(1);
    assertThat(result.diagnostics().get(0).code()).isEqualTo("FLOW_TRUNCATED");
  }

  @Test
  void noEndpointsProducesNoFlowsAndUnknownTargetFails() {
    assertThat(builder.build(List.of(node("type:java:p.T", "type", null)), List.of()).flows())
        .isEmpty();

    List<ModelNode> nodes =
        List.of(
            node("endpoint:http:GET:/x", "endpoint", null),
            node("function:java:p.F", "function", null));
    List<ModelEdge> edges =
        List.of(
            edge("e-handle", "handled_by", "endpoint:http:GET:/x", "function:java:p.F", ""),
            edge("e-bad", "calls", "function:java:p.F", "function:java:p.Missing", ""));
    assertThatThrownBy(() -> builder.build(nodes, edges))
        .isInstanceOf(CorrelationException.class)
        .extracting(e -> ((CorrelationException) e).code())
        .isEqualTo("CORRELATION_INVALID_REFERENCE");
  }

  @Test
  void endpointWithoutHandlerStillProducesRootFlow() {
    FlowBuilder.FlowBuildResult result =
        builder.build(List.of(node("endpoint:http:GET:/empty", "endpoint", null)), List.of());
    assertThat(result.flows()).hasSize(1);
    assertThat(result.flows().get(0).steps()).hasSize(1);
    assertThat(result.flows().get(0).truncated()).isFalse();
  }

  @Test
  void buildsE2eFlowFromFrontendCallerThroughHttpCallsWithAmbiguousAndUnresolvedBranches() {
    ModelNode component =
        typedNode(
            "ui_component:ts:frontend/src/OrderCard.tsx#OrderCard",
            "ui_component",
            "typescript",
            "frontend.ui");
    ModelNode hook =
        typedNode(
            "function:ts:frontend/src/useOrders.ts#useOrders",
            "function",
            "typescript",
            "frontend.hook");
    ModelNode endpointPost = node("endpoint:http:POST:/api/orders", "endpoint", null);
    ModelNode endpointGet = node("endpoint:http:GET:/api/orders", "endpoint", null);
    ModelNode unresolved =
        typedNode(
            "unresolved:http:symbol_not_found:1111111111111111",
            "unresolved",
            "typescript",
            "unresolved");
    ModelNode controller =
        node("function:java:com.example.OrderController#create()", "function", null);
    ModelNode service =
        node("function:java:com.example.OrderService#place()", "function", null);
    List<ModelNode> nodes =
        List.of(component, hook, endpointPost, endpointGet, unresolved, controller, service);
    List<ModelEdge> edges =
        List.of(
            edge(
                "e-http-get",
                "http_calls",
                component.key(),
                endpointGet.key(),
                "REQUEST /api/orders"),
            edge(
                "e-http-post",
                "http_calls",
                component.key(),
                endpointPost.key(),
                "REQUEST /api/orders"),
            edge(
                "e-http-unresolved",
                "http_calls",
                component.key(),
                unresolved.key(),
                "GET /api/missing"),
            edge(
                "e-handle",
                "handled_by",
                endpointPost.key(),
                controller.key(),
                ""),
            edge("e-call", "calls", controller.key(), service.key(), ""),
            edge(
                "e-render-no-entry",
                "renders",
                component.key(),
                hook.key(),
                ""));

    FlowBuilder.FlowBuildResult result = builder.build(nodes, edges);

    assertThat(result.flows()).hasSize(3);
    ModelFlow e2e =
        result.flows().stream().filter(flow -> "e2e".equals(flow.scope())).findFirst().orElseThrow();
    assertThat(e2e.builderVersion()).isEqualTo("2");
    assertThat(e2e.entryNodeKey()).isEqualTo(component.key());
    assertThat(e2e.key()).startsWith("flow:e2e:").hasSize("flow:e2e:".length() + 24);
    assertThat(e2e.steps())
        .extracting(ModelFlowStep::nodeKey)
        .containsExactly(
            component.key(),
            endpointGet.key(),
            endpointPost.key(),
            controller.key(),
            service.key(),
            unresolved.key());
    assertThat(e2e.steps())
        .extracting(ModelFlowStep::isPrimary)
        .containsExactly(true, true, false, false, false, false);
    assertThat(e2e.steps().get(0).parentStepKey()).isNull();
    assertThat(e2e.steps().get(1).parentStepKey()).isEqualTo("s0");
    assertThat(e2e.steps().get(1).branchIndex()).isZero();
    assertThat(e2e.steps().get(2).parentStepKey()).isEqualTo("s0");
    assertThat(e2e.steps().get(2).branchIndex()).isEqualTo(1);
    assertThat(e2e.steps().get(3).parentStepKey()).isEqualTo("s2");
    assertThat(e2e.steps().get(3).viaEdgeKey()).isEqualTo("e-handle");
    assertThat(e2e.steps().get(4).parentStepKey()).isEqualTo("s3");
    assertThat(e2e.steps().get(4).viaEdgeKey()).isEqualTo("e-call");
    assertThat(e2e.steps().get(5).parentStepKey()).isEqualTo("s0");
    assertThat(e2e.steps().get(5).branchIndex()).isEqualTo(2);
    assertThat(result.flows())
        .filteredOn(flow -> "backend".equals(flow.scope()))
        .allSatisfy(flow -> assertThat(flow.builderVersion()).isEqualTo("2"));
  }

  @Test
  void e2eTruncationDiagnosticUsesBuilderVersionTwo() {
    List<ModelNode> nodes = new ArrayList<>();
    List<ModelEdge> edges = new ArrayList<>();
    ModelNode component =
        typedNode(
            "ui_component:ts:frontend/src/Deep.tsx#Deep",
            "ui_component",
            "typescript",
            "frontend.ui");
    nodes.add(component);
    nodes.add(node("endpoint:http:GET:/deep", "endpoint", null));
    nodes.add(node("function:java:p.F0", "function", null));
    edges.add(edge("e-http", "http_calls", component.key(), "endpoint:http:GET:/deep", "GET /deep"));
    edges.add(
        edge("e-handle", "handled_by", "endpoint:http:GET:/deep", "function:java:p.F0", ""));
    for (int i = 1; i <= 30; i++) {
      nodes.add(node("function:java:p.F" + i, "function", null));
      edges.add(
          edge(
              "e-" + i,
              "calls",
              "function:java:p.F" + (i - 1),
              "function:java:p.F" + i,
              ""));
    }
    FlowBuilder.FlowBuildResult result = builder.build(nodes, edges);
    ModelFlow e2e =
        result.flows().stream().filter(flow -> "e2e".equals(flow.scope())).findFirst().orElseThrow();
    assertThat(e2e.truncated()).isTrue();
    assertThat(e2e.steps()).hasSize(FlowBuilder.MAX_DEPTH + 1);
    assertThat(result.diagnostics())
        .filteredOn(d -> d.producerVersion().equals("2"))
        .anySatisfy(
            d -> {
              assertThat(d.code()).isEqualTo("FLOW_TRUNCATED");
              assertThat(d.message()).contains("e2e");
              assertThat(d.details()).containsEntry("flowKey", e2e.key());
            });
  }

  private static ModelNode node(String key, String kind, String metadataStereotype) {
    return typedNode(key, kind, "java", "backend.other");
  }

  private static ModelNode typedNode(
      String key, String kind, String language, String layer) {
    return new ModelNode(
        key,
        kind,
        key.substring(key.indexOf(':') + 1),
        null,
        language,
        null,
        null,
        layer,
        "direct",
        null,
        List.of("ev-test"),
        Map.of());
  }

  private static ModelEdge edge(String key, String kind, String from, String to, String discriminator) {
    return new ModelEdge(
        key,
        kind,
        from,
        to,
        discriminator,
        "direct",
        null,
        null,
        null,
        Map.of(),
        List.of("ev-test"));
  }
}
