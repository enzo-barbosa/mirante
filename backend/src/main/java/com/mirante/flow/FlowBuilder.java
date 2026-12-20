package com.mirante.flow;

import com.mirante.correlation.CorrelationException;
import com.mirante.model.ModelDiagnostic;
import com.mirante.model.ModelEdge;
import com.mirante.model.ModelFlow;
import com.mirante.model.ModelFlowStep;
import com.mirante.model.ModelNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;

/** Constrói fluxos backend em DAG determinístico a partir de endpoints e relações do modelo. */
@Component
public class FlowBuilder {

  public static final String BUILDER_VERSION = "1";
  public static final int MAX_DEPTH = 24;
  public static final int MAX_STEPS = 256;
  public static final String PRODUCER_ID = "flow-builder";

  public record FlowBuildResult(List<ModelFlow> flows, List<ModelDiagnostic> diagnostics) {}

  private static final Comparator<ModelEdge> OUTGOING_ORDER =
      Comparator.comparingInt((ModelEdge edge) -> kindPriority(edge.kind()))
          .thenComparing(ModelEdge::toKey)
          .thenComparing(ModelEdge::discriminator)
          .thenComparing(ModelEdge::key);

  public FlowBuildResult build(List<ModelNode> nodes, List<ModelEdge> edges) {
    Map<String, ModelNode> nodeByKey = new TreeMap<>();
    for (ModelNode node : nodes) nodeByKey.put(node.key(), node);
    Map<String, List<ModelEdge>> outgoing = new TreeMap<>();
    for (ModelEdge edge : edges) {
      outgoing.computeIfAbsent(edge.fromKey(), ignored -> new ArrayList<>()).add(edge);
    }
    for (List<ModelEdge> list : outgoing.values()) list.sort(OUTGOING_ORDER);

    List<ModelFlow> flows = new ArrayList<>();
    List<ModelDiagnostic> diagnostics = new ArrayList<>();
    List<ModelNode> endpoints =
        nodes.stream().filter(node -> "endpoint".equals(node.kind())).sorted(Comparator.comparing(ModelNode::key)).toList();
    for (ModelNode endpoint : endpoints) {
      FlowState state = new FlowState();
      String flowKey = "flow:backend:" + sha256Hex(endpoint.key()).substring(0, 24);
      addRootStep(state, endpoint.key());
      Map<String, String> ancestors = new HashMap<>();
      ancestors.put(endpoint.key(), state.steps.get(0).stepKey());
      explore(endpoint.key(), "s0", 0, true, ancestors, outgoing, nodeByKey, state);
      List<ModelFlowStep> steps = List.copyOf(state.steps);
      ModelFlow flow =
          new ModelFlow(
              flowKey,
              endpoint.key(),
              "backend",
              BUILDER_VERSION,
              state.truncated,
              steps);
      flows.add(flow);
      if (state.truncated) {
        Map<String, Object> details = new TreeMap<>();
        details.put("flowKey", flowKey);
        details.put("entryNodeKey", endpoint.key());
        details.put("maxDepth", MAX_DEPTH);
        details.put("maxSteps", MAX_STEPS);
        diagnostics.add(
            new ModelDiagnostic(
                "FLOW_TRUNCATED",
                "warning",
                "Fluxo backend truncado pelo orçamento de profundidade/passos",
                PRODUCER_ID,
                BUILDER_VERSION,
                null,
                null,
                null,
                null,
                null,
                details));
      }
    }
    flows.sort(Comparator.comparing(ModelFlow::key));
    diagnostics.sort(
        Comparator.comparing(ModelDiagnostic::code)
            .thenComparing(d -> d.path() == null ? "" : d.path())
            .thenComparing(d -> d.startLine() == null ? 0 : d.startLine())
            .thenComparing(ModelDiagnostic::message));
    return new FlowBuildResult(List.copyOf(flows), List.copyOf(diagnostics));
  }

  private static final class FlowState {
    final List<ModelFlowStep> steps = new ArrayList<>();
    boolean truncated;
  }

  private static void addRootStep(FlowState state, String endpointKey) {
    state.steps.add(
        new ModelFlowStep("s0", null, endpointKey, null, 0, 0, true, null));
  }

  private static void explore(
      String nodeKey,
      String parentStepKey,
      int parentDepth,
      boolean parentPrimary,
      Map<String, String> ancestors,
      Map<String, List<ModelEdge>> outgoing,
      Map<String, ModelNode> nodeByKey,
      FlowState state) {
    ModelNode node = nodeByKey.get(nodeKey);
    if (node == null) return;
    if (!allowsOutgoing(node.kind())) return;
    List<ModelEdge> children = outgoing.getOrDefault(nodeKey, List.of());
    int childIndex = 0;
    for (ModelEdge edge : children) {
      if (!allowedKindForNode(node.kind(), edge.kind())) continue;
      if (!nodeByKey.containsKey(edge.toKey())) {
        throw new CorrelationException(
            "CORRELATION_INVALID_REFERENCE", "fluxo referencia nó inexistente");
      }
      if (state.steps.size() >= MAX_STEPS || parentDepth + 1 > MAX_DEPTH) {
        state.truncated = true;
        return;
      }
      int depth = parentDepth + 1;
      boolean primary = parentPrimary && childIndex == 0;
      String stepKey = "s" + state.steps.size();
      String ancestorStep = ancestors.get(edge.toKey());
      int branchIndex = childIndex;
      childIndex++;
      if (ancestorStep != null) {
        state.steps.add(
            new ModelFlowStep(
                stepKey,
                parentStepKey,
                edge.toKey(),
                edge.key(),
                depth,
                branchIndex,
                primary,
                ancestorStep));
        continue;
      }
      state.steps.add(
          new ModelFlowStep(
              stepKey,
              parentStepKey,
              edge.toKey(),
              edge.key(),
              depth,
              branchIndex,
              primary,
              null));
      ancestors.put(edge.toKey(), stepKey);
      explore(edge.toKey(), stepKey, depth, primary, ancestors, outgoing, nodeByKey, state);
      ancestors.remove(edge.toKey());
    }
  }

  private static boolean allowsOutgoing(String nodeKind) {
    return "endpoint".equals(nodeKind) || "function".equals(nodeKind);
  }

  private static boolean allowedKindForNode(String nodeKind, String edgeKind) {
    if ("endpoint".equals(nodeKind)) return "handled_by".equals(edgeKind);
    if ("function".equals(nodeKind)) {
      return "calls".equals(edgeKind)
          || "reads".equals(edgeKind)
          || "writes".equals(edgeKind)
          || "calls_external".equals(edgeKind);
    }
    return false;
  }

  private static int kindPriority(String kind) {
    return switch (kind) {
      case "handled_by" -> 0;
      case "calls" -> 1;
      case "calls_external" -> 2;
      case "reads" -> 3;
      case "writes" -> 4;
      default -> 9;
    };
  }

  private static String sha256Hex(String value) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 indisponível", e);
    }
  }
}
