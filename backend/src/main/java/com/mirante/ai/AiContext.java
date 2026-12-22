package com.mirante.ai;

import com.mirante.model.ModelFinding;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Contexto seletivo e delimitado de um run, pronto para virar dados de prompt (nunca instruções). */
public record AiContext(
    UUID runId,
    String kind,
    String targetKey,
    String question,
    List<String> gaps,
    ContextManifest manifest,
    List<ContextNode> nodes,
    List<ContextEdge> edges,
    List<ContextFlow> flows,
    List<ModelFinding> findings,
    List<ContextEvidence> evidence) {

  public AiContext {
    gaps = gaps == null ? List.of() : List.copyOf(gaps);
    nodes = nodes == null ? List.of() : List.copyOf(nodes);
    edges = edges == null ? List.of() : List.copyOf(edges);
    flows = flows == null ? List.of() : List.copyOf(flows);
    findings = findings == null ? List.of() : List.copyOf(findings);
    evidence = evidence == null ? List.of() : List.copyOf(evidence);
  }

  public record ContextNode(
      String key,
      String kind,
      String name,
      String qualifiedName,
      String layer,
      String derivation,
      String confidence,
      Map<String, Object> metadata,
      List<String> evidenceIds) {
    public ContextNode {
      metadata = metadata == null ? Map.of() : metadata;
      evidenceIds = evidenceIds == null ? List.of() : List.copyOf(evidenceIds);
    }
  }

  public record ContextEdge(
      String key,
      String kind,
      String fromKey,
      String toKey,
      String discriminator,
      String derivation,
      String confidence,
      Map<String, Object> attributes,
      List<String> evidenceIds) {
    public ContextEdge {
      attributes = attributes == null ? Map.of() : attributes;
      evidenceIds = evidenceIds == null ? List.of() : List.copyOf(evidenceIds);
    }
  }

  public record ContextFlow(
      String key,
      String entryNodeKey,
      String scope,
      String builderVersion,
      boolean truncated,
      List<ContextFlowStep> steps) {
    public ContextFlow {
      steps = steps == null ? List.of() : List.copyOf(steps);
    }
  }

  public record ContextFlowStep(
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

  public record ContextEvidence(
      String id,
      String path,
      int startLine,
      int startCol,
      int endLine,
      int endCol,
      String sourceType,
      List<EvidenceLine> lines,
      boolean redacted,
      boolean truncated) {
    public ContextEvidence {
      lines = lines == null ? List.of() : List.copyOf(lines);
    }

    /** Texto exato (redigido) autorizado para citações verbatim; linhas unidas por '\n'. */
    public String text() {
      StringBuilder out = new StringBuilder();
      for (int i = 0; i < lines.size(); i++) {
        if (i > 0) out.append('\n');
        out.append(lines.get(i).text());
      }
      return out.toString();
    }
  }

  public record EvidenceLine(int line, String text) {}
}
