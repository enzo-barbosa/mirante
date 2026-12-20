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

  private static ModelNode node(String key, String kind, String metadataStereotype) {
    return new ModelNode(
        key,
        kind,
        key.substring(key.indexOf(':') + 1),
        null,
        "java",
        null,
        null,
        "backend.other",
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
