package com.mirante.ai;

import java.util.List;
import java.util.UUID;

/** Manifesto determinístico do contexto selecionado para uma interação de IA. */
public record ContextManifest(
    UUID runId,
    String kind,
    String targetKey,
    String contextVersion,
    List<String> nodeKeys,
    List<String> edgeKeys,
    List<String> flowKeys,
    List<String> findingKeys,
    List<String> evidenceIds,
    int estimatedTokens,
    int tokenBudget,
    boolean truncated,
    int redactions,
    int omittedEvidence) {

  public static final String CONTEXT_VERSION = "1";

  public ContextManifest {
    nodeKeys = nodeKeys == null ? List.of() : List.copyOf(nodeKeys);
    edgeKeys = edgeKeys == null ? List.of() : List.copyOf(edgeKeys);
    flowKeys = flowKeys == null ? List.of() : List.copyOf(flowKeys);
    findingKeys = findingKeys == null ? List.of() : List.copyOf(findingKeys);
    evidenceIds = evidenceIds == null ? List.of() : List.copyOf(evidenceIds);
  }
}
