package com.mirante.ai;

import com.mirante.model.ModelFinding;
import java.util.List;
import java.util.Map;

/** Dados brutos (já limitados) que o leitor fornece ao builder de contexto. */
public record AiRunMaterial(
    List<NodeData> nodes,
    List<EdgeData> edges,
    List<FlowData> flows,
    List<ModelFinding> findings,
    List<EvidenceData> evidence,
    int unavailableEvidence,
    boolean truncated) {

  public AiRunMaterial {
    nodes = nodes == null ? List.of() : List.copyOf(nodes);
    edges = edges == null ? List.of() : List.copyOf(edges);
    flows = flows == null ? List.of() : List.copyOf(flows);
    findings = findings == null ? List.of() : List.copyOf(findings);
    evidence = evidence == null ? List.of() : List.copyOf(evidence);
  }

  public record NodeData(
      String key,
      String kind,
      String name,
      String qualifiedName,
      String layer,
      String derivation,
      String confidence,
      Map<String, Object> metadata,
      List<String> evidenceIds) {
    public NodeData {
      metadata = metadata == null ? Map.of() : metadata;
      evidenceIds = evidenceIds == null ? List.of() : List.copyOf(evidenceIds);
    }
  }

  public record EdgeData(
      String key,
      String kind,
      String fromKey,
      String toKey,
      String discriminator,
      String derivation,
      String confidence,
      Map<String, Object> attributes,
      List<String> evidenceIds) {
    public EdgeData {
      attributes = attributes == null ? Map.of() : attributes;
      evidenceIds = evidenceIds == null ? List.of() : List.copyOf(evidenceIds);
    }
  }

  public record FlowData(
      String key,
      String entryNodeKey,
      String scope,
      String builderVersion,
      boolean truncated,
      List<FlowStepData> steps) {
    public FlowData {
      steps = steps == null ? List.of() : List.copyOf(steps);
    }
  }

  public record FlowStepData(
      String stepKey,
      String parentStepKey,
      String nodeKey,
      String nodeKind,
      String nodeName,
      String viaEdgeKey,
      String viaEdgeKind,
      String viaEdgeFromKey,
      String viaEdgeToKey,
      String viaEdgeDerivation,
      int depth,
      int branchIndex,
      boolean primary,
      String cycleTargetStepKey) {}

  public record EvidenceData(
      String id,
      String path,
      int startLine,
      int startCol,
      int endLine,
      int endCol,
      String sourceType,
      List<LineData> lines) {
    public EvidenceData {
      lines = lines == null ? List.of() : List.copyOf(lines);
    }
  }

  public record LineData(int line, String text) {}
}
