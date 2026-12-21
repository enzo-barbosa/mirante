package com.mirante.rules;

import com.mirante.correlation.FactsArtifact;
import com.mirante.model.ModelArtifact;
import com.mirante.model.ModelEdge;
import com.mirante.model.ModelEvidence;
import com.mirante.model.ModelFlow;
import com.mirante.model.ModelNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/** Índices determinísticos do modelo em memória e resolução de evidências dos fatos de regra. */
public final class RuleContext {

  public record RuleSource(FactsArtifact facts, FactsArtifact.RuleFacts ruleFacts) {}

  private final ModelArtifact model;
  private final List<RuleSource> ruleSources;
  private final Map<String, ModelNode> nodes;
  private final Map<String, ModelEdge> edges;
  private final Map<String, List<ModelEdge>> outgoing;
  private final Map<String, List<ModelEdge>> incoming;
  private final Map<String, ModelFlow> flows;
  private final List<ModelFlow> flowList;
  private final Map<String, String> evidenceByAdapterKey;

  public RuleContext(ModelArtifact model, List<FactsArtifact> factsList) {
    this.model = model;
    List<RuleSource> sources = new ArrayList<>();
    if (factsList != null) {
      for (FactsArtifact facts : factsList) {
        if (facts != null && facts.ruleFacts() != null) {
          sources.add(new RuleSource(facts, facts.ruleFacts()));
        }
      }
    }
    sources.sort(Comparator.comparing(source -> source.facts().workerId()));
    this.ruleSources = List.copyOf(sources);

    Map<String, ModelNode> nodeMap = new TreeMap<>();
    for (ModelNode node : model.nodes()) nodeMap.put(node.key(), node);
    this.nodes = java.util.Collections.unmodifiableMap(nodeMap);

    Map<String, ModelEdge> edgeMap = new TreeMap<>();
    Map<String, List<ModelEdge>> outMap = new TreeMap<>();
    Map<String, List<ModelEdge>> inMap = new TreeMap<>();
    for (ModelEdge edge : model.edges()) {
      edgeMap.put(edge.key(), edge);
      outMap.computeIfAbsent(edge.fromKey(), ignored -> new ArrayList<>()).add(edge);
      inMap.computeIfAbsent(edge.toKey(), ignored -> new ArrayList<>()).add(edge);
    }
    for (List<ModelEdge> list : outMap.values()) list.sort(Comparator.comparing(ModelEdge::key));
    for (List<ModelEdge> list : inMap.values()) list.sort(Comparator.comparing(ModelEdge::key));
    this.edges = java.util.Collections.unmodifiableMap(edgeMap);
    this.outgoing = freeze(outMap);
    this.incoming = freeze(inMap);

    Map<String, ModelFlow> flowMap = new TreeMap<>();
    for (ModelFlow flow : model.flows()) flowMap.put(flow.key(), flow);
    this.flows = java.util.Collections.unmodifiableMap(flowMap);
    this.flowList = model.flows().stream().sorted(Comparator.comparing(ModelFlow::key)).toList();

    Map<String, String> evidenceMap = new TreeMap<>();
    for (ModelEvidence evidence : model.evidence()) {
      if (!"adapter".equals(evidence.producerType())) continue;
      String key =
          evidence.producerId()
              + "\n"
              + evidence.producerVersion()
              + "\n"
              + evidence.path()
              + "\n"
              + evidence.startLine()
              + "\n"
              + evidence.startCol()
              + "\n"
              + evidence.endLine()
              + "\n"
              + evidence.endCol()
              + "\n"
              + evidence.sourceType();
      evidenceMap.putIfAbsent(key, evidence.id());
    }
    this.evidenceByAdapterKey = java.util.Collections.unmodifiableMap(evidenceMap);
  }

  private static Map<String, List<ModelEdge>> freeze(Map<String, List<ModelEdge>> source) {
    Map<String, List<ModelEdge>> result = new TreeMap<>();
    for (Map.Entry<String, List<ModelEdge>> entry : source.entrySet()) {
      result.put(entry.getKey(), List.copyOf(entry.getValue()));
    }
    return java.util.Collections.unmodifiableMap(result);
  }

  public ModelArtifact model() {
    return model;
  }

  public List<RuleSource> ruleSources() {
    return ruleSources;
  }

  public boolean hasRuleFacts() {
    return !ruleSources.isEmpty();
  }

  public Map<String, ModelNode> nodes() {
    return nodes;
  }

  public Map<String, ModelEdge> edges() {
    return edges;
  }

  public List<ModelFlow> flows() {
    return flowList;
  }

  public Optional<ModelFlow> flow(String key) {
    return Optional.ofNullable(flows.get(key));
  }

  public Optional<ModelNode> node(String key) {
    return Optional.ofNullable(nodes.get(key));
  }

  public Optional<ModelEdge> edge(String key) {
    return Optional.ofNullable(edges.get(key));
  }

  public List<ModelEdge> outgoing(String nodeKey) {
    return outgoing.getOrDefault(nodeKey, List.of());
  }

  public List<ModelEdge> outgoing(String nodeKey, String kind) {
    return outgoing(nodeKey).stream().filter(edge -> kind.equals(edge.kind())).toList();
  }

  public List<ModelEdge> incoming(String nodeKey) {
    return incoming.getOrDefault(nodeKey, List.of());
  }

  public List<ModelEdge> incoming(String nodeKey, String kind) {
    return incoming(nodeKey).stream().filter(edge -> kind.equals(edge.kind())).toList();
  }

  public List<ModelEdge> edgesBetween(String fromKey, String toKey, String kind) {
    return outgoing(fromKey, kind).stream().filter(edge -> toKey.equals(edge.toKey())).toList();
  }

  public Optional<String> evidenceId(FactsArtifact facts, FactsArtifact.Evidence evidence) {
    if (facts == null || evidence == null) return Optional.empty();
    String key =
        facts.workerId()
            + "\n"
            + facts.workerVersion()
            + "\n"
            + evidence.path()
            + "\n"
            + evidence.startLine()
            + "\n"
            + evidence.startCol()
            + "\n"
            + evidence.endLine()
            + "\n"
            + evidence.endCol()
            + "\n"
            + evidence.sourceType();
    return Optional.ofNullable(evidenceByAdapterKey.get(key));
  }

  public List<String> evidenceIds(
      FactsArtifact facts, Collection<FactsArtifact.Evidence> items) {
    if (items == null) return List.of();
    return items.stream()
        .map(evidence -> evidenceId(facts, evidence))
        .flatMap(Optional::stream)
        .distinct()
        .sorted()
        .toList();
  }

  public String metadataString(ModelNode node, String key) {
    if (node == null || node.metadata() == null) return "";
    Object value = node.metadata().get(key);
    return value == null ? "" : Objects.toString(value, "");
  }

  public boolean isRepositoryFunction(String functionKey) {
    Optional<ModelNode> nodeOpt = node(functionKey);
    if (nodeOpt.isEmpty() || !"function".equals(nodeOpt.get().kind())) return false;
    ModelNode node = nodeOpt.get();
    if (node.parentKey() != null) {
      Optional<ModelNode> owner = node(node.parentKey());
      if (owner.isPresent() && "repository".equals(metadataString(owner.get(), "stereotype"))) {
        return true;
      }
    }
    return !outgoing(functionKey, "reads").isEmpty() || !outgoing(functionKey, "writes").isEmpty();
  }

  public boolean hasTableRead(String functionKey) {
    return !outgoing(functionKey, "reads").isEmpty();
  }
}
