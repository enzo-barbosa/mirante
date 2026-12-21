package com.mirante.rules;

import com.mirante.correlation.FactsArtifact;
import com.mirante.model.ModelArtifact;
import com.mirante.model.ModelCoverage;
import com.mirante.model.ModelEdge;
import com.mirante.model.ModelEvidence;
import com.mirante.model.ModelFinding;
import com.mirante.model.ModelFlow;
import com.mirante.model.ModelFlowStep;
import com.mirante.model.ModelNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class RulesTestSupport {

  private RulesTestSupport() {}

  static FactsArtifact.Evidence codeEvidence(String path, int line) {
    return new FactsArtifact.Evidence(path, line, 1, line, 20, "code", null);
  }

  static FactsArtifact facts(FactsArtifact.RuleFacts ruleFacts) {
    return new FactsArtifact(
        "v0",
        "java-analyzer",
        "0.1.0",
        "java",
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        new FactsArtifact.Coverage(Map.of()),
        ruleFacts);
  }

  static FactsArtifact.RuleFacts ruleFacts(
      List<FactsArtifact.FunctionRule> functions,
      List<FactsArtifact.LoopRule> loops,
      List<FactsArtifact.CallSiteRule> callSites,
      List<FactsArtifact.AssociationRule> associations,
      List<FactsArtifact.AssociationAccessRule> associationAccesses,
      List<FactsArtifact.RepositoryQueryRule> repositoryQueries,
      List<FactsArtifact.ConfigRule> config) {
    return new FactsArtifact.RuleFacts(
        functions, loops, callSites, associations, associationAccesses, repositoryQueries, config);
  }

  static FactsArtifact.CallSiteRule callSite(
      String caller,
      String target,
      String edgeKind,
      String derivation,
      String confidence,
      String heuristicId,
      int order,
      boolean standalone,
      String blockId,
      int statementIndex,
      List<String> assigned,
      List<String> used,
      List<String> loopIds,
      FactsArtifact.Evidence evidence) {
    return new FactsArtifact.CallSiteRule(
        caller,
        target,
        edgeKind,
        derivation,
        confidence,
        heuristicId,
        heuristicId == null ? null : "1",
        order,
        standalone,
        blockId,
        statementIndex,
        assigned,
        used,
        loopIds,
        evidence);
  }

  static ModelFlowStep step(
      String stepKey, String nodeKey, String viaEdgeKey, int depth, int branch, boolean primary) {
    return new ModelFlowStep(stepKey, null, nodeKey, viaEdgeKey, depth, branch, primary, null);
  }

  static final class ModelBuilder {
    private final List<ModelNode> nodes = new ArrayList<>();
    private final List<ModelEdge> edges = new ArrayList<>();
    private final List<ModelFlow> flows = new ArrayList<>();
    private final List<ModelEvidence> evidences = new ArrayList<>();

    ModelBuilder evidence(String id, FactsArtifact.Evidence evidence) {
      evidences.add(
          new ModelEvidence(
              id,
              evidence.path(),
              evidence.startLine(),
              evidence.startCol(),
              evidence.endLine(),
              evidence.endCol(),
              evidence.sourceType(),
              "adapter",
              "java-analyzer",
              "0.1.0",
              null));
      return this;
    }

    ModelBuilder node(
        String key,
        String kind,
        String name,
        String parentKey,
        String stereotype,
        List<String> evidenceIds) {
      return node(key, kind, name, parentKey, stereotype, Map.of(), evidenceIds);
    }

    ModelBuilder node(
        String key,
        String kind,
        String name,
        String parentKey,
        String stereotype,
        Map<String, Object> extraMetadata,
        List<String> evidenceIds) {
      Map<String, Object> metadata = new java.util.TreeMap<>();
      if (stereotype != null) metadata.put("stereotype", stereotype);
      if (extraMetadata != null) metadata.putAll(extraMetadata);
      nodes.add(
          new ModelNode(
              key,
              kind,
              name,
              key,
              "java",
              null,
              parentKey,
              null,
              "direct",
              null,
              List.copyOf(evidenceIds),
              metadata));
      return this;
    }

    ModelBuilder edge(
        String key,
        String kind,
        String fromKey,
        String toKey,
        String derivation,
        Map<String, Object> attributes,
        List<String> evidenceIds) {
      edges.add(
          new ModelEdge(
              key,
              kind,
              fromKey,
              toKey,
              "",
              derivation,
              "inferred".equals(derivation) ? "medium" : null,
              null,
              null,
              attributes == null ? Map.of() : new java.util.TreeMap<>(attributes),
              List.copyOf(evidenceIds)));
      return this;
    }

    ModelBuilder flow(String key, String entryNodeKey, List<ModelFlowStep> steps) {
      flows.add(new ModelFlow(key, entryNodeKey, "backend", "2", false, List.copyOf(steps)));
      return this;
    }

    ModelArtifact build() {
      return new ModelArtifact(
          "v0",
          List.copyOf(nodes),
          List.copyOf(edges),
          List.copyOf(flows),
          List.of(),
          List.copyOf(evidences),
          List.of(),
          new ModelCoverage(new java.util.TreeMap<>(Map.of("model.findings", 0))));
    }
  }

  static String key(String ruleId, ModelFinding finding) {
    return finding.key();
  }
}
