package com.mirante.ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.TreeSet;

/** Contexto efetivo de uma pergunta: contexto inicial + acréscimos validados das ferramentas. */
final class AiQuestionContext {

  private final AiContext initial;
  private final LinkedHashMap<String, AiContext.ContextNode> nodes = new LinkedHashMap<>();
  private final LinkedHashMap<String, AiContext.ContextEdge> edges = new LinkedHashMap<>();
  private final LinkedHashMap<String, AiContext.ContextFlow> flows = new LinkedHashMap<>();
  private final LinkedHashMap<String, com.mirante.model.ModelFinding> findings = new LinkedHashMap<>();
  private final List<AiContext.ContextEvidence> evidence = new ArrayList<>();
  private final List<String> gaps = new ArrayList<>();
  private final int tokenBudget;
  private int estimatedTokens;
  private int redactions;
  private int omittedEvidence;
  private boolean truncated;

  AiQuestionContext(AiContext initial) {
    if (initial == null || initial.manifest() == null) {
      throw new IllegalArgumentException("Contexto de pergunta ausente");
    }
    this.initial = initial;
    for (AiContext.ContextNode node : initial.nodes()) nodes.putIfAbsent(node.key(), node);
    for (AiContext.ContextEdge edge : initial.edges()) edges.putIfAbsent(edge.key(), edge);
    for (AiContext.ContextFlow flow : initial.flows()) flows.putIfAbsent(flow.key(), flow);
    for (com.mirante.model.ModelFinding finding : initial.findings()) {
      findings.putIfAbsent(finding.key(), finding);
    }
    evidence.addAll(initial.evidence());
    gaps.addAll(initial.gaps());
    this.tokenBudget = initial.manifest().tokenBudget();
    this.estimatedTokens = initial.manifest().estimatedTokens();
    this.redactions = initial.manifest().redactions();
    this.omittedEvidence = initial.manifest().omittedEvidence();
    this.truncated = initial.manifest().truncated();
  }

  int estimatedTokens() {
    return estimatedTokens;
  }

  int remainingTokens() {
    return Math.max(0, tokenBudget - estimatedTokens);
  }

  boolean fits(int responseTokens) {
    return responseTokens >= 0 && responseTokens <= remainingTokens();
  }

  void add(AiToolOutcome outcome, int responseTokens) {
    if (outcome == null) return;
    estimatedTokens = Math.min(tokenBudget, estimatedTokens + Math.max(0, responseTokens));
    redactions += Math.max(0, outcome.redactions());
    truncated = truncated || outcome.truncated();
    for (AiContext.ContextNode node : outcome.nodes()) nodes.putIfAbsent(node.key(), node);
    for (AiContext.ContextEdge edge : outcome.edges()) edges.putIfAbsent(edge.key(), edge);
    for (AiContext.ContextFlow flow : outcome.flows()) flows.putIfAbsent(flow.key(), flow);
    for (com.mirante.model.ModelFinding finding : outcome.findings()) {
      findings.putIfAbsent(finding.key(), finding);
    }
    evidence.addAll(outcome.evidence());
    for (String gap : outcome.gaps()) {
      if (gap != null && !gap.isBlank() && !gaps.contains(gap)) gaps.add(gap);
    }
  }

  void markBudgetExceeded(String toolName) {
    truncated = true;
    String gap = "orçamento de contexto insuficiente para a ferramenta " + toolName;
    if (!gaps.contains(gap)) gaps.add(gap);
  }

  AiContext toContext() {
    TreeSet<String> nodeKeys = new TreeSet<>(nodes.keySet());
    TreeSet<String> edgeKeys = new TreeSet<>(edges.keySet());
    TreeSet<String> flowKeys = new TreeSet<>(flows.keySet());
    TreeSet<String> findingKeys = new TreeSet<>(findings.keySet());
    TreeSet<String> evidenceIds = new TreeSet<>();
    for (AiContext.ContextEvidence item : evidence) evidenceIds.add(item.id());
    ContextManifest manifest =
        new ContextManifest(
            initial.runId(),
            "question",
            null,
            ContextManifest.CONTEXT_VERSION,
            List.copyOf(nodeKeys),
            List.copyOf(edgeKeys),
            List.copyOf(flowKeys),
            List.copyOf(findingKeys),
            List.copyOf(evidenceIds),
            estimatedTokens,
            tokenBudget,
            truncated,
            redactions,
            omittedEvidence);
    return new AiContext(
        initial.runId(),
        "question",
        null,
        initial.question(),
        List.copyOf(gaps),
        manifest,
        List.copyOf(nodes.values()),
        List.copyOf(edges.values()),
        List.copyOf(flows.values()),
        List.copyOf(findings.values()),
        List.copyOf(evidence));
  }
}
