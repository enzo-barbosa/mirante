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
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/** Correlação determinística facts v0 (Java + TS) → modelo canônico v0 (evidência, layers, dispatch, HTTP, fluxos). */
@Service
public class ModelCorrelationService {

  public static final String MODEL_VERSION = "v0";
  public static final String CORRELATION_VERSION = "2";
  public static final String INTERFACE_DISPATCH_HEURISTIC = "interface-dispatch";
  public static final String HTTP_CALL_BINDING_HEURISTIC = "http-call-binding";
  public static final String HTTP_CALL_BINDING_VERSION = "1";
  public static final String CORRELATOR_PRODUCER_ID = "correlator";
  private static final Pattern ABSOLUTE_URL =
      Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*://[^/]*(.*)$");
  private static final Pattern SCHEME_RELATIVE_URL = Pattern.compile("^//[^/]*(.*)$");

  private final FlowBuilder flowBuilder;

  public ModelCorrelationService(FlowBuilder flowBuilder) {
    this.flowBuilder = flowBuilder;
  }

  public ModelArtifact correlate(FactsArtifact facts) {
    return correlate(List.of(facts));
  }

  public ModelArtifact correlate(List<FactsArtifact> factsList) {
    if (factsList == null || factsList.isEmpty()) {
      throw new FactsValidationException("artefato facts ausente");
    }
    for (FactsArtifact facts : factsList) {
      if (facts == null) throw new FactsValidationException("artefato facts ausente");
      FactsValidator.validate(facts);
    }
    List<FactsArtifact> orderedFacts = new ArrayList<>(factsList);
    orderedFacts.sort(
        Comparator.comparing(FactsArtifact::language)
            .thenComparing(FactsArtifact::workerId)
            .thenComparing(FactsArtifact::workerVersion));
    Set<String> workerIds = new HashSet<>();
    for (FactsArtifact facts : orderedFacts) {
      if (!workerIds.add(facts.workerId())) {
        throw new FactsValidationException("produtores de fatos duplicados");
      }
    }

    EvidenceRegistry evidenceRegistry = new EvidenceRegistry();

    Map<String, FactsArtifact.Node> factsByKey = new TreeMap<>();
    Map<String, FactsArtifact> nodeOwner = new HashMap<>();
    for (FactsArtifact facts : orderedFacts) {
      for (FactsArtifact.Node node : facts.nodes()) {
        if (factsByKey.put(node.key(), node) != null) {
          throw new FactsValidationException("chave de nó duplicada");
        }
        nodeOwner.put(node.key(), facts);
      }
    }

    List<ModelNode> nodes = new ArrayList<>();
    Map<String, ModelNode> modelByKey = new TreeMap<>();
    for (FactsArtifact.Node node : factsByKey.values()) {
      FactsArtifact owner = nodeOwner.get(node.key());
      List<String> evidenceIds = evidenceIds(evidenceRegistry, owner, node.evidence());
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
    Set<String> edgeKeys = new HashSet<>();
    for (FactsArtifact facts : orderedFacts) {
      for (FactsArtifact.Edge edge : facts.edges()) {
        if (!edgeKeys.add(edge.key())) {
          throw new FactsValidationException("chave de relação duplicada");
        }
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
        if (!semanticEdges.add(semantic(modelEdge))) {
          throw new FactsValidationException("relação semântica duplicada");
        }
        edges.add(modelEdge);
        edgeByKey.put(modelEdge.key(), modelEdge);
      }
    }

    int interfaceDispatchEdges =
        addInterfaceDispatch(factsByKey, modelByKey, edges, edgeByKey, semanticEdges);
    HttpCallBindingResult httpBindings =
        bindHttpCalls(
            orderedFacts,
            modelByKey,
            nodes,
            edges,
            edgeByKey,
            semanticEdges,
            evidenceRegistry);

    List<ModelNode> sortedNodes =
        nodes.stream().sorted(Comparator.comparing(ModelNode::key)).toList();
    List<ModelEdge> sortedEdges =
        edges.stream().sorted(Comparator.comparing(ModelEdge::key)).toList();
    FlowBuilder.FlowBuildResult flowResult = flowBuilder.build(sortedNodes, sortedEdges);

    for (FactsArtifact facts : orderedFacts) {
      registerRuleFactEvidence(evidenceRegistry, facts);
    }

    List<ModelDiagnostic> diagnostics = new ArrayList<>();
    for (FactsArtifact facts : orderedFacts) {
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
    }
    diagnostics.addAll(httpBindings.diagnostics);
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
            orderedFacts,
            sortedNodes,
            sortedEdges,
            flowResult.flows(),
            evidenceList,
            diagnostics,
            interfaceDispatchEdges,
            httpBindings);
    return new ModelArtifact(
        MODEL_VERSION,
        sortedNodes,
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
        .map(item -> registry.register("adapter", facts.workerId(), facts.workerVersion(), item))
        .distinct()
        .sorted()
        .toList();
  }

  private void registerRuleFactEvidence(EvidenceRegistry registry, FactsArtifact facts) {
    FactsArtifact.RuleFacts ruleFacts = facts.ruleFacts();
    if (ruleFacts == null) return;
    for (FactsArtifact.LoopRule item : ruleFacts.loops()) {
      if (item != null && item.evidence() != null) register(registry, facts, item.evidence());
    }
    for (FactsArtifact.CallSiteRule item : ruleFacts.callSites()) {
      if (item != null && item.evidence() != null) register(registry, facts, item.evidence());
    }
    for (FactsArtifact.AssociationRule item : ruleFacts.associations()) {
      if (item != null && item.evidence() != null) register(registry, facts, item.evidence());
    }
    for (FactsArtifact.AssociationAccessRule item : ruleFacts.associationAccesses()) {
      if (item != null && item.evidence() != null) register(registry, facts, item.evidence());
    }
    for (FactsArtifact.RepositoryQueryRule item : ruleFacts.repositoryQueries()) {
      if (item != null && item.evidence() != null) register(registry, facts, item.evidence());
    }
    for (FactsArtifact.ConfigRule item : ruleFacts.config()) {
      if (item != null && item.evidence() != null) register(registry, facts, item.evidence());
    }
  }

  private void register(
      EvidenceRegistry registry, FactsArtifact facts, FactsArtifact.Evidence evidence) {
    registry.register("adapter", facts.workerId(), facts.workerVersion(), evidence);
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

  private HttpCallBindingResult bindHttpCalls(
      List<FactsArtifact> orderedFacts,
      Map<String, ModelNode> modelByKey,
      List<ModelNode> nodes,
      List<ModelEdge> edges,
      Map<String, ModelEdge> edgeByKey,
      Set<String> semanticEdges,
      EvidenceRegistry evidenceRegistry) {
    HttpCallBindingResult result = new HttpCallBindingResult();
    List<EndpointCandidate> endpoints = new ArrayList<>();
    for (ModelNode node : modelByKey.values()) {
      if (!"endpoint".equals(node.kind())) continue;
      String method = metadataString(node.metadata(), "httpMethod");
      String path = metadataString(node.metadata(), "path");
      if (method == null || path == null) continue;
      String normalizedPath = normalizePath(path);
      if (normalizedPath.isEmpty()) continue;
      endpoints.add(
          new EndpointCandidate(node.key(), method.toUpperCase(Locale.ROOT), normalizedPath));
    }
    endpoints.sort(Comparator.comparing(EndpointCandidate::key));

    Map<String, BindingEdgeAccumulator> bindingEdges = new TreeMap<>();
    Map<String, UnresolvedAccumulator> unresolvedNodes = new TreeMap<>();
    for (FactsArtifact facts : orderedFacts) {
      List<FactsArtifact.HttpCall> calls = new ArrayList<>(facts.httpCalls());
      calls.sort(HTTP_CALL_ORDER);
      for (FactsArtifact.HttpCall call : calls) {
        result.total++;
        ModelNode caller = modelByKey.get(call.callerKey());
        if (caller == null) {
          throw new FactsValidationException("callerKey de httpCall referencia nó inexistente");
        }
        List<String> callEvidenceIds = evidenceIds(evidenceRegistry, facts, call.evidence());
        String method = call.httpMethod();
        String urlKind = call.urlKind();
        boolean dynamic =
            "dynamic".equals(urlKind)
                || call.url() == null
                || call.url().isBlank()
                || "<dynamic>".equals(call.url().trim());
        String displayUrl = dynamic ? "<dynamic>" : normalizePath(call.url());
        if (!dynamic && displayUrl.isEmpty()) {
          dynamic = true;
          displayUrl = "<dynamic>";
        }
        String discriminator = method + " " + displayUrl;
        if (!dynamic) {
          List<EndpointCandidate> candidates = matchEndpoints(method, displayUrl, endpoints);
          if (candidates.isEmpty()) {
            result.unlinked++;
            addUnlinked(
                result,
                bindingEdges,
                unresolvedNodes,
                call,
                caller,
                method,
                urlKind,
                displayUrl,
                discriminator,
                "symbol_not_found",
                callEvidenceIds);
          } else if (candidates.size() == 1) {
            result.linked++;
            EndpointCandidate candidate = candidates.get(0);
            addBindingEdge(
                bindingEdges,
                call.callerKey(),
                candidate.key(),
                discriminator,
                "inferred",
                "literal".equals(urlKind) ? "high" : "medium",
                HTTP_CALL_BINDING_HEURISTIC,
                HTTP_CALL_BINDING_VERSION,
                bindingAttributes(method, displayUrl, urlKind, urlKind),
                callEvidenceIds,
                modelByKey.get(candidate.key()).evidenceIds());
          } else {
            result.ambiguous++;
            for (EndpointCandidate candidate : candidates) {
              addBindingEdge(
                  bindingEdges,
                  call.callerKey(),
                  candidate.key(),
                  discriminator,
                  "inferred",
                  "low",
                  HTTP_CALL_BINDING_HEURISTIC,
                  HTTP_CALL_BINDING_VERSION,
                  bindingAttributes(method, displayUrl, urlKind, "ambiguous"),
                  callEvidenceIds,
                  modelByKey.get(candidate.key()).evidenceIds());
            }
            Map<String, Object> details = new TreeMap<>();
            details.put("callerKey", call.callerKey());
            details.put("httpMethod", method);
            details.put("urlKind", urlKind);
            details.put("candidateCount", candidates.size());
            result.diagnostics.add(
                callDiagnostic(
                    "HTTP_CALL_AMBIGUOUS",
                    "Chamada HTTP ambígua com múltiplos endpoints candidatos",
                    call,
                    details));
          }
        } else {
          result.unlinked++;
          addUnlinked(
              result,
              bindingEdges,
              unresolvedNodes,
              call,
              caller,
              method,
              urlKind,
              displayUrl,
              discriminator,
              "dynamic",
              callEvidenceIds);
        }
      }
    }

    for (UnresolvedAccumulator unresolved : unresolvedNodes.values()) {
      if (modelByKey.containsKey(unresolved.key)) {
        throw new FactsValidationException("chave de nó duplicada");
      }
      Map<String, Object> metadata = new TreeMap<>();
      metadata.put("reason", unresolved.reason);
      metadata.put("hint", unresolved.hint);
      metadata.put("expectedKind", "endpoint");
      ModelNode node =
          new ModelNode(
              unresolved.key,
              "unresolved",
              unresolved.name,
              null,
              "typescript",
              unresolved.moduleKey,
              null,
              "unresolved",
              "direct",
              null,
              List.copyOf(new TreeSet<>(unresolved.evidenceIds)),
              metadata);
      nodes.add(node);
      modelByKey.put(node.key(), node);
    }
    for (BindingEdgeAccumulator accumulator : bindingEdges.values()) {
      if (edgeByKey.containsKey(accumulator.key)) {
        throw new FactsValidationException("chave de relação duplicada");
      }
      ModelEdge edge =
          new ModelEdge(
              accumulator.key,
              "http_calls",
              accumulator.fromKey,
              accumulator.toKey,
              accumulator.discriminator,
              accumulator.derivation,
              accumulator.confidence,
              accumulator.heuristicId,
              accumulator.heuristicVersion,
              new TreeMap<>(accumulator.attributes),
              List.copyOf(new TreeSet<>(accumulator.evidenceIds)));
      if (!semanticEdges.add(semantic(edge))) {
        throw new FactsValidationException("relação semântica duplicada");
      }
      edges.add(edge);
      edgeByKey.put(edge.key(), edge);
    }
    return result;
  }

  private void addUnlinked(
      HttpCallBindingResult result,
      Map<String, BindingEdgeAccumulator> bindingEdges,
      Map<String, UnresolvedAccumulator> unresolvedNodes,
      FactsArtifact.HttpCall call,
      ModelNode caller,
      String method,
      String urlKind,
      String displayUrl,
      String discriminator,
      String reason,
      List<String> callEvidenceIds) {
    String identity = method + "\n" + displayUrl;
    String nodeKey =
        "unresolved:http:" + reason + ":" + sha256Hex(identity).substring(0, 16);
    String hint = method + " " + displayUrl;
    UnresolvedAccumulator unresolved =
        unresolvedNodes.computeIfAbsent(
            nodeKey,
            ignored ->
                new UnresolvedAccumulator(
                    nodeKey, hint, hint, reason, caller.moduleKey()));
    unresolved.evidenceIds.addAll(callEvidenceIds);
    addBindingEdge(
        bindingEdges,
        call.callerKey(),
        nodeKey,
        discriminator,
        "direct",
        null,
        null,
        null,
        bindingAttributes(method, displayUrl, urlKind, "unlinked"),
        callEvidenceIds,
        List.of());
    Map<String, Object> details = new TreeMap<>();
    details.put("callerKey", call.callerKey());
    details.put("httpMethod", method);
    details.put("urlKind", urlKind);
    details.put("reason", reason);
    result.diagnostics.add(
        callDiagnostic(
            "HTTP_CALL_UNLINKED",
            "dynamic".equals(reason)
                ? "Chamada HTTP com URL dinâmica não vinculada a endpoint"
                : "Chamada HTTP sem endpoint correspondente",
            call,
            details));
  }

  private void addBindingEdge(
      Map<String, BindingEdgeAccumulator> bindingEdges,
      String fromKey,
      String toKey,
      String discriminator,
      String derivation,
      String confidence,
      String heuristicId,
      String heuristicVersion,
      Map<String, Object> attributes,
      Collection<String> callEvidence,
      Collection<String> endpointEvidence) {
    String semantic = fromKey + "|" + toKey + "|http_calls|" + discriminator;
    BindingEdgeAccumulator accumulator = bindingEdges.get(semantic);
    if (accumulator == null) {
      String edgeKey =
          "edge:http_calls:"
              + sha256Hex(fromKey + "\n" + toKey + "\nhttp_calls\n" + discriminator)
                  .substring(0, 24);
      accumulator =
          new BindingEdgeAccumulator(
              edgeKey,
              fromKey,
              toKey,
              discriminator,
              derivation,
              confidence,
              heuristicId,
              heuristicVersion,
              new TreeMap<>(attributes));
      bindingEdges.put(semantic, accumulator);
    }
    accumulator.evidenceIds.addAll(callEvidence);
    accumulator.evidenceIds.addAll(endpointEvidence);
  }

  private static Map<String, Object> bindingAttributes(
      String method, String displayUrl, String urlKind, String matchKind) {
    Map<String, Object> attributes = new TreeMap<>();
    attributes.put("httpMethod", method);
    attributes.put("urlTemplate", displayUrl);
    attributes.put("urlKind", urlKind);
    attributes.put("matchKind", matchKind);
    return attributes;
  }

  private static ModelDiagnostic callDiagnostic(
      String code,
      String message,
      FactsArtifact.HttpCall call,
      Map<String, Object> details) {
    FactsArtifact.Evidence location = call.evidence().get(0);
    return new ModelDiagnostic(
        code,
        "warning",
        message,
        CORRELATOR_PRODUCER_ID,
        CORRELATION_VERSION,
        location.path(),
        location.startLine(),
        location.startCol(),
        location.endLine(),
        location.endCol(),
        details);
  }

  private static List<EndpointCandidate> matchEndpoints(
      String callMethod, String callPath, List<EndpointCandidate> endpoints) {
    List<EndpointCandidate> matched = new ArrayList<>();
    for (EndpointCandidate endpoint : endpoints) {
      if (!methodMatches(callMethod, endpoint.method)) continue;
      if (!pathMatches(callPath, endpoint.path)) continue;
      matched.add(endpoint);
    }
    return matched;
  }

  private static boolean methodMatches(String callMethod, String endpointMethod) {
    if ("REQUEST".equals(callMethod)) return true;
    return "ANY".equals(endpointMethod) || callMethod.equals(endpointMethod);
  }

  private static boolean pathMatches(String callPath, String endpointPath) {
    List<String> callSegments = segments(callPath);
    List<String> endpointSegments = segments(endpointPath);
    if (callSegments.size() != endpointSegments.size()) return false;
    for (int index = 0; index < callSegments.size(); index++) {
      String callSegment = callSegments.get(index);
      String endpointSegment = endpointSegments.get(index);
      if ("{}".equals(endpointSegment)) {
        if (!callSegment.isEmpty()) continue;
        return false;
      }
      if (!endpointSegment.equals(callSegment)) return false;
    }
    return true;
  }

  private static List<String> segments(String path) {
    if ("/".equals(path)) return List.of();
    String value = path.startsWith("/") ? path.substring(1) : path;
    if (value.isEmpty()) return List.of();
    return List.of(value.split("/", -1));
  }

  private static String normalizePath(String raw) {
    if (raw == null) return "";
    String value = raw.trim();
    if (value.isEmpty()) return "";
    int query = value.indexOf('?');
    if (query >= 0) value = value.substring(0, query);
    int hash = value.indexOf('#');
    if (hash >= 0) value = value.substring(0, hash);
    Matcher absolute = ABSOLUTE_URL.matcher(value);
    if (absolute.matches()) {
      value = absolute.group(1);
    } else {
      Matcher schemeRelative = SCHEME_RELATIVE_URL.matcher(value);
      if (schemeRelative.matches()) value = schemeRelative.group(1);
    }
    if (value.isEmpty()) return "/";
    if (!value.startsWith("/")) value = "/" + value;
    value = value.replaceAll("/{2,}", "/");
    value = value.replaceAll("\\{[^{}]*\\}", "{}");
    while (value.length() > 1 && value.endsWith("/")) {
      value = value.substring(0, value.length() - 1);
    }
    return value;
  }

  private static String metadataString(Map<String, Object> metadata, String key) {
    if (metadata == null) return null;
    Object value = metadata.get(key);
    return value instanceof String text && !text.isBlank() ? text : null;
  }

  private static final Comparator<FactsArtifact.HttpCall> HTTP_CALL_ORDER =
      (left, right) -> {
        int compared = compareStrings(left.callerKey(), right.callerKey());
        if (compared != 0) return compared;
        compared = compareStrings(left.httpMethod(), right.httpMethod());
        if (compared != 0) return compared;
        compared = compareStrings(left.url(), right.url());
        if (compared != 0) return compared;
        compared = compareStrings(left.urlKind(), right.urlKind());
        if (compared != 0) return compared;
        FactsArtifact.Evidence leftEvidence = left.evidence().get(0);
        FactsArtifact.Evidence rightEvidence = right.evidence().get(0);
        compared = compareStrings(leftEvidence.path(), rightEvidence.path());
        if (compared != 0) return compared;
        compared = Integer.compare(leftEvidence.startLine(), rightEvidence.startLine());
        if (compared != 0) return compared;
        compared = Integer.compare(leftEvidence.startCol(), rightEvidence.startCol());
        if (compared != 0) return compared;
        return compareStrings(leftEvidence.endLine() + ":" + leftEvidence.endCol(), rightEvidence.endLine() + ":" + rightEvidence.endCol());
      };

  private static int compareStrings(String left, String right) {
    String safeLeft = left == null ? "" : left;
    String safeRight = right == null ? "" : right;
    return safeLeft.compareTo(safeRight);
  }

  private static final class EndpointCandidate {
    final String key;
    final String method;
    final String path;

    EndpointCandidate(String key, String method, String path) {
      this.key = key;
      this.method = method;
      this.path = path;
    }

    String key() {
      return key;
    }
  }

  private static final class BindingEdgeAccumulator {
    final String key;
    final String fromKey;
    final String toKey;
    final String discriminator;
    final String derivation;
    final String confidence;
    final String heuristicId;
    final String heuristicVersion;
    final Map<String, Object> attributes;
    final Set<String> evidenceIds = new TreeSet<>();

    BindingEdgeAccumulator(
        String key,
        String fromKey,
        String toKey,
        String discriminator,
        String derivation,
        String confidence,
        String heuristicId,
        String heuristicVersion,
        Map<String, Object> attributes) {
      this.key = key;
      this.fromKey = fromKey;
      this.toKey = toKey;
      this.discriminator = discriminator;
      this.derivation = derivation;
      this.confidence = confidence;
      this.heuristicId = heuristicId;
      this.heuristicVersion = heuristicVersion;
      this.attributes = attributes;
    }
  }

  private static final class UnresolvedAccumulator {
    final String key;
    final String name;
    final String hint;
    final String reason;
    final String moduleKey;
    final Set<String> evidenceIds = new TreeSet<>();

    UnresolvedAccumulator(
        String key, String name, String hint, String reason, String moduleKey) {
      this.key = key;
      this.name = name;
      this.hint = hint;
      this.reason = reason;
      this.moduleKey = moduleKey;
    }
  }

  private static final class HttpCallBindingResult {
    int total;
    int linked;
    int ambiguous;
    int unlinked;
    final List<ModelDiagnostic> diagnostics = new ArrayList<>();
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
    if ("unresolved".equals(node.kind())) return "unresolved";
    if ("typescript".equals(node.language())) {
      return switch (node.kind()) {
        case "module" -> "frontend.module";
        case "ui_component" -> "frontend.ui";
        case "function" -> isHook(node) ? "frontend.hook" : "frontend.other";
        default -> "frontend.other";
      };
    }
    return switch (node.kind()) {
      case "module" -> "backend.module";
      case "endpoint" -> "backend.endpoint";
      case "table" -> "backend.table";
      case "external_service" -> "external";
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

  private static boolean isHook(FactsArtifact.Node node) {
    if (node.metadata() == null) return false;
    return "hook".equals(node.metadata().get("kind"));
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
      List<FactsArtifact> factsList,
      List<ModelNode> nodes,
      List<ModelEdge> edges,
      List<ModelFlow> flows,
      List<ModelEvidence> evidence,
      List<ModelDiagnostic> diagnostics,
      int interfaceDispatchEdges,
      HttpCallBindingResult httpBindings) {
    Map<String, Integer> metrics = new TreeMap<>();
    for (FactsArtifact facts : factsList) {
      if (facts.coverage() == null) continue;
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
    metrics.put("correlation.http_calls", httpBindings.total);
    metrics.put("correlation.http_calls_linked", httpBindings.linked);
    metrics.put("correlation.http_calls_ambiguous", httpBindings.ambiguous);
    metrics.put("correlation.http_calls_unlinked", httpBindings.unlinked);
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
