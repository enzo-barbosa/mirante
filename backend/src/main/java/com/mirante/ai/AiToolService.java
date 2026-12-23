package com.mirante.ai;

import com.mirante.api.ApiDtos;
import com.mirante.api.ApiException;
import com.mirante.api.ApiQueryRepository;
import com.mirante.api.EvidenceSnippetService;
import com.mirante.model.ModelFinding;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Ferramentas read-only de IA no escopo de um run, com validação, limites e redaction. */
@Service
public class AiToolService {

  private static final int MAX_ARGUMENTS_CHARS = 4096;
  private static final int MAX_KEY_CHARS = 512;
  private static final int MAX_EVIDENCE_ID_CHARS = 128;
  private static final int MAX_SEARCH_QUERY_CHARS = 200;
  private static final int MAX_EVIDENCE_DESCRIPTORS = 20;
  private static final int MAX_FLOW_STEPS = 60;
  private static final int MAX_SPAN_LINES = 40;
  private static final int MAX_SPAN_CHARS = 4000;
  private static final Set<String> EDGE_KINDS =
      Set.of(
          "depends_on",
          "extends",
          "implements",
          "calls",
          "handled_by",
          "http_calls",
          "reads",
          "writes",
          "maps_to",
          "calls_external",
          "renders");
  private static final Set<String> DIRECTIONS = Set.of("in", "out", "both");

  private final ApiQueryRepository queries;
  private final EvidenceSnippetService snippets;
  private final ObjectMapper objectMapper;
  private final List<AiProviderClient.AiCompletionRequest.ToolDefinition> definitions;

  public AiToolService(
      ApiQueryRepository queries,
      EvidenceSnippetService snippets,
      ObjectMapper objectMapper) {
    this.queries = queries;
    this.snippets = snippets;
    this.objectMapper = objectMapper;
    this.definitions = buildDefinitions();
  }

  public List<AiProviderClient.AiCompletionRequest.ToolDefinition> definitions() {
    return List.copyOf(definitions);
  }

  public AiToolOutcome execute(UUID runId, AiProviderClient.ToolCall call) {
    if (runId == null || call == null || call.name() == null) {
      return AiToolOutcome.error("TOOL_NOT_FOUND", "Ferramenta desconhecida");
    }
    try {
      JsonNode args = parseArguments(call.argumentsJson());
      return switch (call.name()) {
        case "get_node" -> getNode(runId, args);
        case "neighbors" -> neighbors(runId, args);
        case "get_flow" -> getFlow(runId, args);
        case "get_finding" -> getFinding(runId, args);
        case "read_span" -> readSpan(runId, args);
        case "search_symbol" -> searchSymbol(runId, args);
        default -> AiToolOutcome.error("TOOL_NOT_FOUND", "Ferramenta desconhecida");
      };
    } catch (AiToolException e) {
      return AiToolOutcome.error(e.code(), e.getMessage());
    } catch (RuntimeException e) {
      return AiToolOutcome.error("TOOL_FAILED", "Falha ao executar ferramenta");
    }
  }

  private AiToolOutcome getNode(UUID runId, JsonNode args) {
    requireOnly(args, Set.of("key"));
    String key = requiredText(args, "key", MAX_KEY_CHARS);
    ApiQueryRepository.NodeRow row =
        queries.node(runId, key).orElseThrow(() -> toolError("NODE_NOT_FOUND", "Nó não encontrado"));
    MapRedaction metadata = redactMap(parseMap(row.metadataJson()));
    EvidenceDescriptors evidence =
        descriptors(
            runId,
            queries.nodeEvidence(runId, key).stream().map(ApiDtos.EvidenceView::id).toList());
    LinkedHashMap<String, Object> node = linked();
    node.put("key", row.key());
    node.put("kind", row.kind());
    node.put("name", row.name());
    node.put("qualifiedName", row.qualifiedName());
    node.put("language", row.language());
    node.put("moduleKey", row.moduleKey());
    node.put("parentKey", row.parentKey());
    node.put("layer", row.layer());
    node.put("derivation", row.derivation());
    node.put("confidence", row.confidence());
    node.put("metadata", metadata.value());
    node.put("evidence", evidence.items());
    LinkedHashMap<String, Object> response = linked();
    response.put("node", node);
    response.put("truncated", evidence.truncated());
    AiContext.ContextNode contextNode =
        new AiContext.ContextNode(
            row.key(),
            row.kind(),
            row.name(),
            row.qualifiedName(),
            row.layer(),
            row.derivation(),
            row.confidence(),
            metadata.value(),
            evidence.ids());
    return new AiToolOutcome(
        response,
        List.of(contextNode),
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        metadata.redactions(),
        evidence.truncated(),
        List.of());
  }

  private AiToolOutcome neighbors(UUID runId, JsonNode args) {
    requireOnly(args, Set.of("key", "direction", "kind", "limit"));
    String key = requiredText(args, "key", MAX_KEY_CHARS);
    String direction =
        optionalText(args, "direction", 16) == null
            ? "both"
            : optionalText(args, "direction", 16);
    if (!DIRECTIONS.contains(direction)) throw toolError("INVALID_ARGUMENT", "direction inválido");
    String kind = optionalText(args, "kind", 64);
    if (kind != null && !EDGE_KINDS.contains(kind)) {
      throw toolError("INVALID_ARGUMENT", "kind inválido");
    }
    int limit = optionalInt(args, "limit", 1, 50, 20);
    long nodeId =
        queries.nodeId(runId, key).orElseThrow(() -> toolError("NODE_NOT_FOUND", "Nó não encontrado"));
    List<ApiDtos.NeighborItem> fetched = queries.neighbors(runId, nodeId, direction, kind, limit + 1);
    boolean truncated = fetched.size() > limit;
    List<ApiDtos.NeighborItem> items =
        truncated ? List.copyOf(fetched.subList(0, limit)) : List.copyOf(fetched);
    List<Map<String, Object>> responseItems = new ArrayList<>();
    List<AiContext.ContextNode> nodes = new ArrayList<>();
    List<AiContext.ContextEdge> edges = new ArrayList<>();
    int redactions = 0;
    for (ApiDtos.NeighborItem item : items) {
      ApiDtos.NodeSummary neighbor = item.neighbor();
      ApiDtos.EdgeView edge = item.edge();
      MapRedaction attributes = redactMap(jsonNodeToMap(edge.attributes()));
      redactions += attributes.redactions();
      LinkedHashMap<String, Object> response = linked();
      response.put("direction", item.direction());
      response.put("neighbor", nodeSummary(neighbor));
      response.put("edge", edgeSummary(edge, attributes.value()));
      responseItems.add(response);
      nodes.add(
          new AiContext.ContextNode(
              neighbor.key(),
              neighbor.kind(),
              neighbor.name(),
              neighbor.qualifiedName(),
              neighbor.layer(),
              null,
              null,
              Map.of(),
              List.of()));
      edges.add(
          new AiContext.ContextEdge(
              edge.key(),
              edge.kind(),
              edge.fromKey(),
              edge.toKey(),
              edge.discriminator(),
              edge.derivation(),
              edge.confidence(),
              attributes.value(),
              edge.evidenceIds()));
    }
    LinkedHashMap<String, Object> response = linked();
    response.put("key", key);
    response.put("direction", direction);
    response.put("kind", kind);
    response.put("limit", limit);
    response.put("truncated", truncated);
    response.put("items", responseItems);
    return new AiToolOutcome(
        response,
        nodes,
        edges,
        List.of(),
        List.of(),
        List.of(),
        redactions,
        truncated,
        List.of());
  }

  private AiToolOutcome getFlow(UUID runId, JsonNode args) {
    requireOnly(args, Set.of("key"));
    String key = requiredText(args, "key", MAX_KEY_CHARS);
    ApiDtos.FlowDetail detail =
        queries.flowDetail(runId, key).orElseThrow(() -> toolError("FLOW_NOT_FOUND", "Fluxo não encontrado"));
    boolean truncated = detail.truncated() || detail.steps().size() > MAX_FLOW_STEPS;
    List<ApiDtos.FlowStepView> steps =
        detail.steps().size() > MAX_FLOW_STEPS
            ? detail.steps().subList(0, MAX_FLOW_STEPS)
            : detail.steps();
    List<Map<String, Object>> responseSteps = new ArrayList<>();
    List<AiContext.ContextFlowStep> contextSteps = new ArrayList<>();
    LinkedHashMap<String, AiContext.ContextNode> nodeMap = new LinkedHashMap<>();
    LinkedHashMap<String, AiContext.ContextEdge> edgeMap = new LinkedHashMap<>();
    int redactions = 0;
    for (ApiDtos.FlowStepView step : steps) {
      ApiDtos.FlowEdgeSummary via = step.viaEdge();
      Map<String, Object> attributes = Map.of();
      if (via != null) {
        MapRedaction redacted = redactMap(jsonNodeToMap(via.attributes()));
        attributes = redacted.value();
        redactions += redacted.redactions();
      }
      LinkedHashMap<String, Object> responseStep = linked();
      responseStep.put("stepKey", step.stepKey());
      responseStep.put("parentStepKey", step.parentStepKey());
      responseStep.put("nodeKey", step.nodeKey());
      responseStep.put("depth", step.depth());
      responseStep.put("branchIndex", step.branchIndex());
      responseStep.put("primary", step.isPrimary());
      responseStep.put("cycleTargetStepKey", step.cycleTargetStepKey());
      responseStep.put("node", nodeSummary(step.node()));
      responseStep.put(
          "viaEdge",
          via == null
              ? null
              : flowEdgeSummary(
                  via.key(), via.kind(), via.fromKey(), via.toKey(), via.discriminator(), via.derivation(), attributes));
      responseSteps.add(responseStep);
      ApiDtos.NodeSummary node = step.node();
      if (node != null) {
        nodeMap.putIfAbsent(
            node.key(),
            new AiContext.ContextNode(
                node.key(),
                node.kind(),
                node.name(),
                node.qualifiedName(),
                node.layer(),
                null,
                null,
                Map.of(),
                List.of()));
      }
      if (via != null) {
        edgeMap.putIfAbsent(
            via.key(),
            new AiContext.ContextEdge(
                via.key(),
                via.kind(),
                via.fromKey(),
                via.toKey(),
                via.discriminator(),
                via.derivation(),
                null,
                attributes,
                List.of()));
      }
      contextSteps.add(
          new AiContext.ContextFlowStep(
              step.stepKey(),
              step.parentStepKey(),
              step.nodeKey(),
              node == null ? null : node.kind(),
              node == null ? null : node.name(),
              step.viaEdgeKey(),
              via == null ? null : via.kind(),
              via == null ? null : via.fromKey(),
              via == null ? null : via.toKey(),
              via == null ? null : via.derivation(),
              step.depth(),
              step.branchIndex(),
              step.isPrimary(),
              step.cycleTargetStepKey()));
    }
    AiContext.ContextFlow contextFlow =
        new AiContext.ContextFlow(
            detail.key(), detail.entryNodeKey(), detail.scope(), detail.builderVersion(), truncated, contextSteps);
    LinkedHashMap<String, Object> response = linked();
    response.put("key", detail.key());
    response.put("entryNodeKey", detail.entryNodeKey());
    response.put("scope", detail.scope());
    response.put("builderVersion", detail.builderVersion());
    response.put("truncated", truncated);
    response.put("steps", responseSteps);
    return new AiToolOutcome(
        response,
        List.copyOf(nodeMap.values()),
        List.copyOf(edgeMap.values()),
        List.of(contextFlow),
        List.of(),
        List.of(),
        redactions,
        truncated,
        List.of());
  }

  private AiToolOutcome getFinding(UUID runId, JsonNode args) {
    requireOnly(args, Set.of("key"));
    String key = requiredText(args, "key", MAX_KEY_CHARS);
    ModelFinding finding =
        queries.findings(runId).stream()
            .filter(item -> key.equals(item.key()))
            .findFirst()
            .orElseThrow(() -> toolError("FINDING_NOT_FOUND", "Achado não encontrado"));
    int[] redactionCount = {0};
    ModelFinding redacted = AiContextBuilder.redactFinding(finding, redactionCount);
    EvidenceDescriptors evidence = descriptors(runId, finding.evidenceIds());
    LinkedHashMap<String, Object> response = linked();
    response.put("finding", toMap(redacted));
    response.put("evidence", evidence.items());
    response.put("truncated", evidence.truncated());
    return new AiToolOutcome(
        response,
        List.of(),
        List.of(),
        List.of(),
        List.of(redacted),
        List.of(),
        redactionCount[0],
        evidence.truncated(),
        List.of());
  }

  private AiToolOutcome readSpan(UUID runId, JsonNode args) {
    requireOnly(args, Set.of("evidenceId", "contextLines", "maxLines"));
    String evidenceId = requiredText(args, "evidenceId", MAX_EVIDENCE_ID_CHARS);
    int contextLines = optionalInt(args, "contextLines", 0, 5, 2);
    int maxLines = optionalInt(args, "maxLines", 1, MAX_SPAN_LINES, MAX_SPAN_LINES);
    ApiQueryRepository.EvidenceRow evidence =
        queries
            .evidence(runId, evidenceId)
            .orElseThrow(() -> toolError("EVIDENCE_NOT_FOUND", "Evidência não encontrada"));
    if (SecretRedactor.isSensitivePath(evidence.path())) {
      throw toolError("EVIDENCE_NOT_FOUND", "Evidência não encontrada");
    }
    ApiDtos.Snippet snippet;
    try {
      snippet = snippets.snippet(runId, evidenceId, contextLines, maxLines);
    } catch (ApiException e) {
      throw toolError("EVIDENCE_NOT_FOUND", "Evidência não encontrada");
    }
    List<AiContext.EvidenceLine> lines = new ArrayList<>();
    List<Map<String, Object>> responseLines = new ArrayList<>();
    int chars = 0;
    int redactions = 0;
    boolean truncated = snippet.truncated();
    for (ApiDtos.SnippetLine line : snippet.lines()) {
      if (lines.size() >= MAX_SPAN_LINES) {
        truncated = true;
        break;
      }
      SecretRedactor.Result redacted = SecretRedactor.redact(line.text() == null ? "" : line.text());
      redactions += redacted.redactions();
      String text = redacted.text();
      int remaining = MAX_SPAN_CHARS - chars;
      if (remaining <= 0) {
        truncated = true;
        break;
      }
      if (text.length() > remaining) {
        text = truncate(text, remaining);
        truncated = true;
      }
      lines.add(new AiContext.EvidenceLine(line.line(), text));
      LinkedHashMap<String, Object> item = linked();
      item.put("line", line.line());
      item.put("text", text);
      responseLines.add(item);
      chars += text.length();
      if (truncated) break;
    }
    if (lines.isEmpty()) throw toolError("EVIDENCE_NOT_FOUND", "Evidência não encontrada");
    AiContext.ContextEvidence contextEvidence =
        new AiContext.ContextEvidence(
            evidence.id(),
            evidence.path(),
            evidence.startLine(),
            evidence.startCol(),
            evidence.endLine(),
            evidence.endCol(),
            evidence.sourceType(),
            lines,
            redactions > 0,
            truncated);
    LinkedHashMap<String, Object> response = linked();
    response.put("evidenceId", evidence.id());
    response.put("path", evidence.path());
    response.put("sourceType", evidence.sourceType());
    response.put("startLine", evidence.startLine());
    response.put("startCol", evidence.startCol());
    response.put("endLine", evidence.endLine());
    response.put("endCol", evidence.endCol());
    response.put("fromLine", snippet.fromLine());
    response.put("toLine", snippet.toLine());
    response.put("truncated", truncated);
    response.put("redacted", redactions > 0);
    response.put("lines", responseLines);
    return new AiToolOutcome(
        response,
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        List.of(contextEvidence),
        redactions,
        truncated,
        List.of());
  }

  private AiToolOutcome searchSymbol(UUID runId, JsonNode args) {
    requireOnly(args, Set.of("query", "limit"));
    String query = requiredText(args, "query", MAX_SEARCH_QUERY_CHARS);
    int limit = optionalInt(args, "limit", 1, 20, 10);
    List<ApiDtos.NodeSummary> fetched = queries.search(runId, query, limit + 1);
    boolean truncated = fetched.size() > limit;
    List<ApiDtos.NodeSummary> items = truncated ? fetched.subList(0, limit) : fetched;
    List<Map<String, Object>> responseItems = new ArrayList<>();
    List<AiContext.ContextNode> nodes = new ArrayList<>();
    for (ApiDtos.NodeSummary item : items) {
      responseItems.add(nodeSummary(item));
      nodes.add(
          new AiContext.ContextNode(
              item.key(),
              item.kind(),
              item.name(),
              item.qualifiedName(),
              item.layer(),
              null,
              null,
              Map.of(),
              List.of()));
    }
    LinkedHashMap<String, Object> response = linked();
    response.put("query", query);
    response.put("limit", limit);
    response.put("truncated", truncated);
    response.put("items", responseItems);
    return new AiToolOutcome(
        response, nodes, List.of(), List.of(), List.of(), List.of(), 0, truncated, List.of());
  }

  private JsonNode parseArguments(String argumentsJson) {
    String json = argumentsJson == null || argumentsJson.isBlank() ? "{}" : argumentsJson;
    if (json.length() > MAX_ARGUMENTS_CHARS) {
      throw toolError("INVALID_ARGUMENT", "Argumentos inválidos");
    }
    try {
      JsonNode args = objectMapper.readTree(json);
      if (args == null || !args.isObject()) {
        throw toolError("INVALID_ARGUMENT", "Argumentos inválidos");
      }
      return args;
    } catch (AiToolException e) {
      throw e;
    } catch (Exception e) {
      throw toolError("INVALID_ARGUMENT", "Argumentos inválidos");
    }
  }

  private static void requireOnly(JsonNode args, Set<String> allowed) {
    for (String field : args.propertyNames()) {
      if (!allowed.contains(field)) throw toolError("INVALID_ARGUMENT", "Argumento desconhecido");
    }
  }

  private static String requiredText(JsonNode args, String field, int maxLength) {
    String value = optionalText(args, field, maxLength);
    if (value == null) throw toolError("INVALID_ARGUMENT", "Argumento obrigatório ausente");
    return value;
  }

  private static String optionalText(JsonNode args, String field, int maxLength) {
    JsonNode node = args.get(field);
    if (node == null || node.isNull()) return null;
    if (!node.isString()) throw toolError("INVALID_ARGUMENT", "Argumento inválido");
    String value = node.asString();
    if (value.isBlank() || value.length() > maxLength) {
      throw toolError("INVALID_ARGUMENT", "Argumento inválido");
    }
    return value;
  }

  private static int optionalInt(JsonNode args, String field, int min, int max, int defaultValue) {
    JsonNode node = args.get(field);
    if (node == null || node.isNull()) return defaultValue;
    if (!node.isIntegralNumber()) throw toolError("INVALID_ARGUMENT", "Argumento inválido");
    long value = node.asLong();
    if (value < min || value > max) throw toolError("INVALID_ARGUMENT", "Argumento inválido");
    return (int) value;
  }

  private EvidenceDescriptors descriptors(UUID runId, List<String> evidenceIds) {
    if (evidenceIds == null || evidenceIds.isEmpty()) {
      return new EvidenceDescriptors(List.of(), List.of(), false);
    }
    List<Map<String, Object>> items = new ArrayList<>();
    List<String> ids = new ArrayList<>();
    TreeSet<String> sorted = new TreeSet<>();
    for (String id : evidenceIds) {
      if (id != null && !id.isBlank()) sorted.add(id);
    }
    boolean truncated = false;
    for (String id : sorted) {
      if (items.size() >= MAX_EVIDENCE_DESCRIPTORS) {
        truncated = true;
        break;
      }
      var rowOpt = queries.evidence(runId, id);
      if (rowOpt.isEmpty()) continue;
      ApiQueryRepository.EvidenceRow row = rowOpt.get();
      if (SecretRedactor.isSensitivePath(row.path())) continue;
      LinkedHashMap<String, Object> descriptor = linked();
      descriptor.put("evidenceId", row.id());
      descriptor.put("path", row.path());
      descriptor.put("sourceType", row.sourceType());
      descriptor.put("startLine", row.startLine());
      descriptor.put("startCol", row.startCol());
      descriptor.put("endLine", row.endLine());
      descriptor.put("endCol", row.endCol());
      items.add(descriptor);
      ids.add(row.id());
    }
    return new EvidenceDescriptors(List.copyOf(items), List.copyOf(ids), truncated);
  }

  private Map<String, Object> toMap(Object value) {
    try {
      return objectMapper.readValue(
          objectMapper.writeValueAsString(value),
          objectMapper.getTypeFactory().constructMapType(TreeMap.class, String.class, Object.class));
    } catch (Exception e) {
      throw new IllegalStateException("Falha ao serializar objeto de ferramenta");
    }
  }

  private Map<String, Object> parseMap(String json) {
    if (json == null || json.isBlank()) return new TreeMap<>();
    try {
      Map<String, Object> parsed =
          objectMapper.readValue(
              json,
              objectMapper.getTypeFactory().constructMapType(TreeMap.class, String.class, Object.class));
      return parsed == null ? new TreeMap<>() : parsed;
    } catch (Exception e) {
      return new TreeMap<>();
    }
  }

  private Map<String, Object> jsonNodeToMap(JsonNode node) {
    if (node == null || node.isNull()) return new TreeMap<>();
    try {
      Map<String, Object> parsed =
          objectMapper.readValue(
              objectMapper.writeValueAsString(node),
              objectMapper.getTypeFactory().constructMapType(TreeMap.class, String.class, Object.class));
      return parsed == null ? new TreeMap<>() : parsed;
    } catch (Exception e) {
      return new TreeMap<>();
    }
  }

  private MapRedaction redactMap(Map<String, Object> value) {
    SecretRedactor.ObjectResult result = SecretRedactor.redactObject(value == null ? Map.of() : value);
    @SuppressWarnings("unchecked")
    Map<String, Object> redacted = (Map<String, Object>) result.value();
    return new MapRedaction(redacted, result.redactions());
  }

  private static Map<String, Object> nodeSummary(ApiDtos.NodeSummary node) {
    if (node == null) return Map.of();
    LinkedHashMap<String, Object> out = linked();
    out.put("key", node.key());
    out.put("kind", node.kind());
    out.put("name", node.name());
    out.put("qualifiedName", node.qualifiedName());
    out.put("layer", node.layer());
    return out;
  }

  private static Map<String, Object> edgeSummary(ApiDtos.EdgeView edge, Map<String, Object> attributes) {
    LinkedHashMap<String, Object> out = linked();
    out.put("key", edge.key());
    out.put("kind", edge.kind());
    out.put("fromKey", edge.fromKey());
    out.put("toKey", edge.toKey());
    out.put("discriminator", edge.discriminator());
    out.put("derivation", edge.derivation());
    out.put("confidence", edge.confidence());
    out.put("attributes", attributes);
    out.put("evidenceIds", edge.evidenceIds());
    return out;
  }

  private static Map<String, Object> flowEdgeSummary(
      String key,
      String kind,
      String fromKey,
      String toKey,
      String discriminator,
      String derivation,
      Map<String, Object> attributes) {
    LinkedHashMap<String, Object> out = linked();
    out.put("key", key);
    out.put("kind", kind);
    out.put("fromKey", fromKey);
    out.put("toKey", toKey);
    out.put("discriminator", discriminator);
    out.put("derivation", derivation);
    out.put("attributes", attributes);
    return out;
  }

  private static LinkedHashMap<String, Object> linked() {
    return new LinkedHashMap<>();
  }

  private static String truncate(String value, int maxChars) {
    if (value.length() <= maxChars) return value;
    int end = Math.max(0, maxChars);
    if (end > 0 && Character.isHighSurrogate(value.charAt(end - 1))) end--;
    return value.substring(0, end);
  }

  private static AiToolException toolError(String code, String message) {
    return new AiToolException(code, message);
  }

  private static Map<String, Object> objectSchema(
      Map<String, Object> properties, List<String> required) {
    LinkedHashMap<String, Object> schema = linked();
    schema.put("type", "object");
    schema.put("additionalProperties", false);
    schema.put("properties", properties);
    schema.put("required", required);
    return schema;
  }

  private static Map<String, Object> stringProperty(int maxLength, String... enumValues) {
    LinkedHashMap<String, Object> property = linked();
    property.put("type", "string");
    property.put("minLength", 1);
    property.put("maxLength", maxLength);
    if (enumValues.length > 0) property.put("enum", List.of(enumValues));
    return property;
  }

  private static Map<String, Object> intProperty(int minimum, int maximum) {
    LinkedHashMap<String, Object> property = linked();
    property.put("type", "integer");
    property.put("minimum", minimum);
    property.put("maximum", maximum);
    return property;
  }

  private static List<AiProviderClient.AiCompletionRequest.ToolDefinition> buildDefinitions() {
    List<AiProviderClient.AiCompletionRequest.ToolDefinition> list = new ArrayList<>();
    list.add(
        new AiProviderClient.AiCompletionRequest.ToolDefinition(
            "get_node",
            "Lê um nó do modelo arquitetural do run e suas evidências resumidas.",
            objectSchema(
                Map.of("key", stringProperty(MAX_KEY_CHARS)),
                List.of("key"))));
    list.add(
        new AiProviderClient.AiCompletionRequest.ToolDefinition(
            "neighbors",
            "Lista vizinhos de um nó do modelo por direção e tipo de relação.",
            objectSchema(
                Map.of(
                    "key", stringProperty(MAX_KEY_CHARS),
                    "direction", stringProperty(16, "in", "out", "both"),
                    "kind", stringProperty(64, EDGE_KINDS.stream().sorted().toArray(String[]::new)),
                    "limit", intProperty(1, 50)),
                List.of("key"))));
    list.add(
        new AiProviderClient.AiCompletionRequest.ToolDefinition(
            "get_flow",
            "Lê um fluxo pré-computado do run e seus passos.",
            objectSchema(
                Map.of("key", stringProperty(MAX_KEY_CHARS)),
                List.of("key"))));
    list.add(
        new AiProviderClient.AiCompletionRequest.ToolDefinition(
            "get_finding",
            "Lê um achado do run com evidências resumidas.",
            objectSchema(
                Map.of("key", stringProperty(MAX_KEY_CHARS)),
                List.of("key"))));
    list.add(
        new AiProviderClient.AiCompletionRequest.ToolDefinition(
            "read_span",
            "Lê o trecho de fonte de uma evidência do run (texto redigido) para citação literal.",
            objectSchema(
                Map.of(
                    "evidenceId", stringProperty(MAX_EVIDENCE_ID_CHARS),
                    "contextLines", intProperty(0, 5),
                    "maxLines", intProperty(1, MAX_SPAN_LINES)),
                List.of("evidenceId"))));
    list.add(
        new AiProviderClient.AiCompletionRequest.ToolDefinition(
            "search_symbol",
            "Busca lexicalmente símbolos e nós do run.",
            objectSchema(
                Map.of(
                    "query", stringProperty(MAX_SEARCH_QUERY_CHARS),
                    "limit", intProperty(1, 20)),
                List.of("query"))));
    return List.copyOf(list);
  }

  private record MapRedaction(Map<String, Object> value, int redactions) {}

  private record EvidenceDescriptors(
      List<Map<String, Object>> items, List<String> ids, boolean truncated) {}
}
