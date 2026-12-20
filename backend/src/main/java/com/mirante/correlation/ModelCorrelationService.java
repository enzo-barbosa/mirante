package com.mirante.correlation;

import com.mirante.flow.FlowBuilder;
import com.mirante.model.ModelArtifact;
import com.mirante.model.ModelCoverage;
import com.mirante.model.ModelDiagnostic;
import com.mirante.model.ModelEdge;
import com.mirante.model.ModelEvidence;
import com.mirante.model.ModelFlow;
import com.mirante.model.ModelNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.stereotype.Service;

/** Correlação determinística facts v0 → modelo canônico v0 (evidência, layers, dispatch, fluxos). */
@Service
public class ModelCorrelationService {

  public static final String MODEL_VERSION = "v0";
  public static final String CORRELATION_VERSION = "1";
  public static final String INTERFACE_DISPATCH_HEURISTIC = "interface-dispatch";

  private final FlowBuilder flowBuilder;

  public ModelCorrelationService(FlowBuilder flowBuilder) {
    this.flowBuilder = flowBuilder;
  }

  public ModelArtifact correlate(FactsArtifact facts) {
    FactsValidator.validate(facts);
    EvidenceRegistry evidenceRegistry = new EvidenceRegistry();

    Map<String, FactsArtifact.Node> factsByKey = new TreeMap<>();
    for (FactsArtifact.Node node : facts.nodes()) factsByKey.put(node.key(), node);

    List<ModelNode> nodes = new ArrayList<>();
    Map<String, ModelNode> modelByKey = new TreeMap<>();
    for (FactsArtifact.Node node : factsByKey.values()) {
      List<String> evidenceIds = evidenceIds(evidenceRegistry, facts, node.evidence());
      Map<String, Object> metadata =
          node.metadata() == null ? new TreeMap<>() : new TreeMap<>(node.metadata());
      ModelNode modelNode =
          new ModelNode(
              node.key(),
              node.kind(),
              node.name(),
              node.qualifiedName(),
              node.language(),
              node.moduleKey(),
              node.parentKey(),
              layerOf(node, factsByKey),
              node.derivation(),
              node.confidence(),
              evidenceIds,
              metadata);
      nodes.add(modelNode);
      modelByKey.put(modelNode.key(), modelNode);
    }

    List<ModelEdge> edges = new ArrayList<>();
    Map<String, ModelEdge> edgeByKey = new HashMap<>();
    Set<String> semanticEdges = new HashSet<>();
    for (FactsArtifact.Edge edge : facts.edges()) {
      List<String> evidenceIds = evidenceIds(evidenceRegistry, facts, edge.evidence());
      Map<String, Object> attributes =
          edge.attributes() == null ? new TreeMap<>() : new TreeMap<>(edge.attributes());
      ModelEdge modelEdge =
          new ModelEdge(
              edge.key(),
              edge.kind(),
              edge.fromKey(),
              edge.toKey(),
              edge.discriminator(),
              edge.derivation(),
              edge.confidence(),
              edge.heuristicId(),
              edge.heuristicVersion(),
              attributes,
              evidenceIds);
      edges.add(modelEdge);
      edgeByKey.put(modelEdge.key(), modelEdge);
      semanticEdges.add(semantic(modelEdge));
    }

    int interfaceDispatchEdges =
        addInterfaceDispatch(factsByKey, modelByKey, edges, edgeByKey, semanticEdges);

    List<ModelEdge> sortedEdges =
        edges.stream().sorted(Comparator.comparing(ModelEdge::key)).toList();
    FlowBuilder.FlowBuildResult flowResult = flowBuilder.build(nodes, sortedEdges);

    List<ModelDiagnostic> diagnostics = new ArrayList<>();
    for (FactsArtifact.Diagnostic diagnostic : facts.diagnostics()) {
      diagnostics.add(
          new ModelDiagnostic(
              diagnostic.code(),
              diagnostic.severity(),
              diagnostic.message(),
              facts.workerId(),
              facts.workerVersion(),
              diagnostic.path(),
              diagnostic.startLine(),
              diagnostic.startCol(),
              diagnostic.endLine(),
              diagnostic.endCol(),
              diagnostic.details() == null ? null : new TreeMap<>(diagnostic.details())));
    }
    diagnostics.addAll(flowResult.diagnostics());
    diagnostics.sort(
        Comparator.comparing(ModelDiagnostic::code)
            .thenComparing(d -> d.path() == null ? "" : d.path())
            .thenComparing(d -> d.startLine() == null ? 0 : d.startLine())
            .thenComparing(ModelDiagnostic::message)
            .thenComparing(ModelDiagnostic::producerId));

    List<ModelEvidence> evidenceList =
        evidenceRegistry.all().stream().sorted(Comparator.comparing(ModelEvidence::id)).toList();
    ModelCoverage coverage =
        coverage(
            facts,
            nodes,
            sortedEdges,
            flowResult.flows(),
            evidenceList,
            diagnostics,
            interfaceDispatchEdges);
    return new ModelArtifact(
        MODEL_VERSION,
        List.copyOf(nodes),
        sortedEdges,
        flowResult.flows(),
        List.of(),
        evidenceList,
        List.copyOf(diagnostics),
        coverage);
  }

  private List<String> evidenceIds(
      EvidenceRegistry registry, FactsArtifact facts, List<FactsArtifact.Evidence> items) {
    return items.stream()
        .map(
            item ->
                registry.register(
                    "adapter", facts.workerId(), facts.workerVersion(), item))
        .distinct()
        .sorted()
        .toList();
  }

  private int addInterfaceDispatch(
      Map<String, FactsArtifact.Node> factsByKey,
      Map<String, ModelNode> modelByKey,
      List<ModelEdge> edges,
      Map<String, ModelEdge> edgeByKey,
      Set<String> semanticEdges) {
    Map<String, List<ModelEdge>> implementsByType = new HashMap<>();
    Map<String, List<ModelEdge>> extendsByType = new HashMap<>();
    Set<String> edgeKeys = new HashSet<>(edgeByKey.keySet());
    for (ModelEdge edge : edges) {
      if ("implements".equals(edge.kind())) {
        implementsByType.computeIfAbsent(edge.fromKey(), ignored -> new ArrayList<>()).add(edge);
      } else if ("extends".equals(edge.kind())) {
        extendsByType.computeIfAbsent(edge.fromKey(), ignored -> new ArrayList<>()).add(edge);
      }
    }
    for (List<ModelEdge> value : implementsByType.values()) {
      value.sort(Comparator.comparing(ModelEdge::key));
    }
    for (List<ModelEdge> value : extendsByType.values()) {
      value.sort(Comparator.comparing(ModelEdge::key));
    }

    Map<String, List<FactsArtifact.Node>> functionsByOwner = new HashMap<>();
    for (FactsArtifact.Node node : factsByKey.values()) {
      if ("function".equals(node.kind()) && node.parentKey() != null) {
        functionsByOwner.computeIfAbsent(node.parentKey(), ignored -> new ArrayList<>()).add(node);
      }
    }
    for (List<FactsArtifact.Node> functions : functionsByOwner.values()) {
      functions.sort(Comparator.comparing(FactsArtifact.Node::key));
    }

    int added = 0;
    List<String> typeKeys = new ArrayList<>();
    for (FactsArtifact.Node node : factsByKey.values()) {
      if ("type".equals(node.kind())) typeKeys.add(node.key());
    }
    typeKeys.sort(String::compareTo);
    for (String typeKey : typeKeys) {
      if ("interface".equals(symbolKind(factsByKey.get(typeKey)))) continue;
      Map<String, Set<String>> interfaceEvidence = new TreeMap<>();
      collectInterfaces(
          typeKey,
          factsByKey,
          implementsByType,
          extendsByType,
          interfaceEvidence,
          new HashSet<>());
      if (interfaceEvidence.isEmpty()) continue;
      List<String> classChain = classChain(typeKey, factsByKey, extendsByType);
      for (Map.Entry<String, Set<String>> entry : interfaceEvidence.entrySet()) {
        String interfaceKey = entry.getKey();
        for (FactsArtifact.Node interfaceFunction :
            functionsByOwner.getOrDefault(interfaceKey, List.of())) {
          String interfaceSignature = signature(interfaceFunction);
          FactsArtifact.Node implementation = null;
          for (String classKey : classChain) {
            for (FactsArtifact.Node candidate :
                functionsByOwner.getOrDefault(classKey, List.of())) {
              if (signature(candidate).equals(interfaceSignature)) {
                implementation = candidate;
                break;
              }
            }
            if (implementation != null) break;
          }
          if (implementation == null) continue;
          String semantic =
              interfaceFunction.key()
                  + "|"
                  + implementation.key()
                  + "|calls|"
                  + INTERFACE_DISPATCH_HEURISTIC;
          if (semanticEdges.contains(semantic)) continue;
          String edgeKey =
              "edge:calls:dispatch:"
                  + sha256Hex(interfaceFunction.key() + "\n" + implementation.key())
                      .substring(0, 24);
          if (!edgeKeys.add(edgeKey)) continue;
          ModelNode targetNode = modelByKey.get(implementation.key());
          if (targetNode == null) continue;
          Set<String> evidenceIds = new TreeSet<>(entry.getValue());
          evidenceIds.addAll(targetNode.evidenceIds());
          Map<String, Object> attributes = new TreeMap<>();
          attributes.put("dispatch", "interface");
          ModelEdge dispatchEdge =
              new ModelEdge(
                  edgeKey,
                  "calls",
                  interfaceFunction.key(),
                  implementation.key(),
                  INTERFACE_DISPATCH_HEURISTIC,
                  "inferred",
                  "medium",
                  INTERFACE_DISPATCH_HEURISTIC,
                  "1",
                  attributes,
                  List.copyOf(evidenceIds));
          edges.add(dispatchEdge);
          edgeByKey.put(edgeKey, dispatchEdge);
          semanticEdges.add(semantic);
          added++;
        }
      }
    }
    return added;
  }

  private void collectInterfaces(
      String typeKey,
      Map<String, FactsArtifact.Node> factsByKey,
      Map<String, List<ModelEdge>> implementsByType,
      Map<String, List<ModelEdge>> extendsByType,
      Map<String, Set<String>> evidenceByInterface,
      Set<String> visited) {
    if (!visited.add(typeKey)) return;
    for (ModelEdge implementsEdge : implementsByType.getOrDefault(typeKey, List.of())) {
      FactsArtifact.Node targetNode = factsByKey.get(implementsEdge.toKey());
      if (targetNode == null || !"type".equals(targetNode.kind())) continue;
      if (!"interface".equals(symbolKind(targetNode))) continue;
      Set<String> evidence =
          evidenceByInterface.computeIfAbsent(implementsEdge.toKey(), ignored -> new TreeSet<>());
      evidence.addAll(implementsEdge.evidenceIds());
      collectSuperInterfaces(
          implementsEdge.toKey(),
          factsByKey,
          extendsByType,
          evidenceByInterface,
          evidence,
          new HashSet<>());
    }
    for (ModelEdge extendsEdge : extendsByType.getOrDefault(typeKey, List.of())) {
      FactsArtifact.Node targetNode = factsByKey.get(extendsEdge.toKey());
      if (targetNode == null || !"type".equals(targetNode.kind())) continue;
      if ("interface".equals(symbolKind(targetNode))) continue;
      collectInterfaces(
          extendsEdge.toKey(),
          factsByKey,
          implementsByType,
          extendsByType,
          evidenceByInterface,
          visited);
    }
  }

  private void collectSuperInterfaces(
      String interfaceKey,
      Map<String, FactsArtifact.Node> factsByKey,
      Map<String, List<ModelEdge>> extendsByType,
      Map<String, Set<String>> evidenceByInterface,
      Set<String> pathEvidence,
      Set<String> visited) {
    if (!visited.add(interfaceKey)) return;
    for (ModelEdge extendsEdge : extendsByType.getOrDefault(interfaceKey, List.of())) {
      FactsArtifact.Node targetNode = factsByKey.get(extendsEdge.toKey());
      if (targetNode == null || !"type".equals(targetNode.kind())) continue;
      if (!"interface".equals(symbolKind(targetNode))) continue;
      Set<String> evidence =
          evidenceByInterface.computeIfAbsent(extendsEdge.toKey(), ignored -> new TreeSet<>());
      evidence.addAll(pathEvidence);
      evidence.addAll(extendsEdge.evidenceIds());
      collectSuperInterfaces(
          extendsEdge.toKey(), factsByKey, extendsByType, evidenceByInterface, evidence, visited);
    }
  }

  private List<String> classChain(
      String typeKey,
      Map<String, FactsArtifact.Node> factsByKey,
      Map<String, List<ModelEdge>> extendsByType) {
    List<String> chain = new ArrayList<>();
    Set<String> visited = new HashSet<>();
    List<String> queue = new ArrayList<>();
    queue.add(typeKey);
    for (int i = 0; i < queue.size(); i++) {
      String current = queue.get(i);
      if (!visited.add(current)) continue;
      FactsArtifact.Node node = factsByKey.get(current);
      if (node == null) continue;
      if (!"interface".equals(symbolKind(node))) chain.add(current);
      for (ModelEdge edge : extendsByType.getOrDefault(current, List.of())) {
        if (factsByKey.containsKey(edge.toKey())) queue.add(edge.toKey());
      }
    }
    return chain;
  }

  private static String symbolKind(FactsArtifact.Node node) {
    if (node == null || node.metadata() == null) return "class";
    Object value = node.metadata().get("symbolKind");
    return value instanceof String text ? text : "class";
  }

  private static String signature(FactsArtifact.Node function) {
    Object value = function.metadata() == null ? null : function.metadata().get("signature");
    String text = value instanceof String s ? s : function.name() + "()";
    return text.replaceAll("\\s+", "");
  }

  private String layerOf(FactsArtifact.Node node, Map<String, FactsArtifact.Node> factsByKey) {
    return switch (node.kind()) {
      case "module" -> "backend.module";
      case "endpoint" -> "backend.endpoint";
      case "table" -> "backend.table";
      case "external_service" -> "external";
      case "unresolved" -> "unresolved";
      case "type" -> layerForStereotype(node.metadata());
      case "function" -> {
        Object ownerKey = node.metadata() == null ? null : node.metadata().get("ownerKey");
        if (ownerKey instanceof String key && factsByKey.containsKey(key)) {
          yield layerForStereotype(factsByKey.get(key).metadata());
        }
        yield "backend.other";
      }
      default -> "backend.other";
    };
  }

  private static String layerForStereotype(Map<String, Object> metadata) {
    Object value = metadata == null ? null : metadata.get("stereotype");
    String stereotype = value instanceof String text ? text : "unknown";
    return switch (stereotype) {
      case "controller" -> "backend.controller";
      case "service" -> "backend.service";
      case "repository" -> "backend.repository";
      case "entity" -> "backend.entity";
      case "configuration" -> "backend.configuration";
      case "client" -> "backend.client";
      case "job" -> "backend.job";
      case "listener" -> "backend.listener";
      default -> "backend.other";
    };
  }

  private static String semantic(ModelEdge edge) {
    return edge.fromKey()
        + "|"
        + edge.toKey()
        + "|"
        + edge.kind()
        + "|"
        + edge.discriminator();
  }

  private ModelCoverage coverage(
      FactsArtifact facts,
      List<ModelNode> nodes,
      List<ModelEdge> edges,
      List<ModelFlow> flows,
      List<ModelEvidence> evidence,
      List<ModelDiagnostic> diagnostics,
      int interfaceDispatchEdges) {
    Map<String, Integer> metrics = new TreeMap<>();
    if (facts.coverage() != null) {
      for (Map.Entry<String, Integer> entry : facts.coverage().metrics().entrySet()) {
        metrics.put("worker." + facts.language() + "." + entry.getKey(), entry.getValue());
      }
    }
    metrics.put("model.nodes", nodes.size());
    for (ModelNode node : nodes) metrics.merge("model.nodes." + node.kind(), 1, Integer::sum);
    metrics.put(
        "model.unresolved_nodes",
        (int) nodes.stream().filter(node -> "unresolved".equals(node.kind())).count());
    metrics.put("model.edges", edges.size());
    for (ModelEdge edge : edges) metrics.merge("model.edges." + edge.kind(), 1, Integer::sum);
    metrics.put("model.evidence", evidence.size());
    metrics.put("model.diagnostics", diagnostics.size());
    metrics.put("model.flows", flows.size());
    metrics.put("model.flow_steps", flows.stream().mapToInt(flow -> flow.steps().size()).sum());
    metrics.put(
        "model.flows.truncated", (int) flows.stream().filter(ModelFlow::truncated).count());
    metrics.put("model.findings", 0);
    metrics.put("correlation.interface_dispatch_edges", interfaceDispatchEdges);
    return new ModelCoverage(metrics);
  }

  private static final class EvidenceRegistry {
    private final Map<String, ModelEvidence> byId = new TreeMap<>();

    String register(
        String producerType, String producerId, String producerVersion, FactsArtifact.Evidence item) {
      String identity =
          producerType
              + "\n"
              + producerId
              + "\n"
              + producerVersion
              + "\n"
              + item.path()
              + "\n"
              + item.startLine()
              + "\n"
              + item.startCol()
              + "\n"
              + item.endLine()
              + "\n"
              + item.endCol()
              + "\n"
              + item.sourceType();
      String id = "ev-" + sha256Hex(identity).substring(0, 24);
      byId.computeIfAbsent(
          id,
          ignored ->
              new ModelEvidence(
                  id,
                  item.path(),
                  item.startLine(),
                  item.startCol(),
                  item.endLine(),
                  item.endCol(),
                  item.sourceType(),
                  producerType,
                  producerId,
                  producerVersion,
                  item.note()));
      return id;
    }

    List<ModelEvidence> all() {
      return List.copyOf(byId.values());
    }
  }

  private static String sha256Hex(String text) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 indisponível", e);
    }
  }
}
