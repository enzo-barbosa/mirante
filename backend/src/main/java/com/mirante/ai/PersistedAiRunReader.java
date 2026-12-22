package com.mirante.ai;

import com.mirante.api.ApiDtos;
import com.mirante.api.ApiException;
import com.mirante.api.ApiQueryRepository;
import com.mirante.api.EvidenceSnippetService;
import com.mirante.model.ModelFinding;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/** Leitura somente do run persistido para o contexto de IA, com limites de origem. */
@Repository
public class PersistedAiRunReader implements AiRunReader {

  static final int MAX_MODULE_NODES = 80;
  static final int MAX_MODULE_EDGES = 80;
  static final int MAX_FLOW_STEPS = 60;
  static final int ANCHOR_FLOW_STEPS = 30;
  static final int MAX_ANCHOR_KEYS = 20;
  static final int MAX_ANCHOR_FLOWS = 3;
  static final int MAX_OVERVIEW_MODULES = 30;
  static final int MAX_OVERVIEW_DESTINATIONS = 20;
  static final int MAX_QUESTION_FINDINGS = 100;
  static final int MAX_EVIDENCE_SOURCES = 24;
  static final int SNIPPET_CONTEXT_LINES = 2;
  static final int SNIPPET_MAX_LINES = 40;

  private final JdbcClient jdbc;
  private final ObjectMapper objectMapper;
  private final ApiQueryRepository queries;
  private final EvidenceSnippetService snippets;

  public PersistedAiRunReader(
      JdbcClient jdbc,
      ObjectMapper objectMapper,
      ApiQueryRepository queries,
      EvidenceSnippetService snippets) {
    this.jdbc = jdbc;
    this.objectMapper = objectMapper;
    this.queries = queries;
    this.snippets = snippets;
  }

  @Override
  public Optional<AiRunMaterial> load(UUID runId, String kind, String targetKey) {
    return switch (kind) {
      case "module" -> loadModule(runId, targetKey);
      case "flow" -> loadFlow(runId, targetKey);
      case "finding" -> loadFinding(runId, targetKey);
      case "question" -> loadQuestion(runId);
      default -> Optional.empty();
    };
  }

  private Optional<AiRunMaterial> loadModule(UUID runId, String moduleKey) {
    Optional<AiRunMaterial.NodeData> module = loadNode(runId, moduleKey);
    if (module.isEmpty() || !"module".equals(module.get().kind())) return Optional.empty();
    List<AiRunMaterial.NodeData> fetchedNodes = moduleNodes(runId, moduleKey, MAX_MODULE_NODES + 1);
    boolean truncated = fetchedNodes.size() > MAX_MODULE_NODES;
    List<AiRunMaterial.NodeData> nodes =
        truncated ? List.copyOf(fetchedNodes.subList(0, MAX_MODULE_NODES)) : fetchedNodes;
    List<AiRunMaterial.EdgeData> fetchedEdges = moduleEdges(runId, moduleKey, MAX_MODULE_EDGES + 1);
    if (fetchedEdges.size() > MAX_MODULE_EDGES) {
      truncated = true;
      fetchedEdges = fetchedEdges.subList(0, MAX_MODULE_EDGES);
    }
    Set<String> nodeKeys = keys(nodes, AiRunMaterial.NodeData::key);
    Set<String> edgeKeys = keys(fetchedEdges, AiRunMaterial.EdgeData::key);
    List<ModelFinding> findings =
        queries.findings(runId).stream()
            .filter(f -> anchoredTo(f, nodeKeys, edgeKeys, Set.of()))
            .toList();
    Set<String> evidenceIds = new TreeSet<>();
    addNodeEvidenceIds(evidenceIds, nodes);
    addEdgeEvidenceIds(evidenceIds, fetchedEdges);
    addFindingEvidenceIds(evidenceIds, findings);
    EvidenceLoad load = loadEvidence(runId, evidenceIds);
    return Optional.of(
        new AiRunMaterial(
            nodes,
            fetchedEdges,
            List.of(),
            findings,
            load.items(),
            load.unavailable(),
            truncated || load.truncated()));
  }

  private Optional<AiRunMaterial> loadFlow(UUID runId, String flowKey) {
    Optional<ApiDtos.FlowDetail> detailOpt = queries.flowDetail(runId, flowKey);
    if (detailOpt.isEmpty()) return Optional.empty();
    ApiDtos.FlowDetail detail = detailOpt.get();
    boolean truncated = detail.truncated() || detail.steps().size() > MAX_FLOW_STEPS;
    List<ApiDtos.FlowStepView> steps =
        detail.steps().size() > MAX_FLOW_STEPS
            ? detail.steps().subList(0, MAX_FLOW_STEPS)
            : detail.steps();
    AiRunMaterial.FlowData flowData = flowData(detail, steps, truncated);
    Set<String> nodeKeys = new LinkedHashSet<>();
    Set<String> edgeKeys = new LinkedHashSet<>();
    for (ApiDtos.FlowStepView step : steps) {
      nodeKeys.add(step.nodeKey());
      if (step.viaEdgeKey() != null) edgeKeys.add(step.viaEdgeKey());
    }
    List<AiRunMaterial.NodeData> nodes = loadNodes(runId, nodeKeys);
    List<AiRunMaterial.EdgeData> edges = loadEdges(runId, edgeKeys);
    List<ModelFinding> findings =
        queries.findings(runId).stream()
            .filter(f -> anchoredTo(f, nodeKeys, edgeKeys, Set.of(flowKey)))
            .toList();
    Set<String> evidenceIds = new TreeSet<>();
    addNodeEvidenceIds(evidenceIds, nodes);
    addEdgeEvidenceIds(evidenceIds, edges);
    addFindingEvidenceIds(evidenceIds, findings);
    EvidenceLoad load = loadEvidence(runId, evidenceIds);
    return Optional.of(
        new AiRunMaterial(
            nodes,
            edges,
            List.of(flowData),
            findings,
            load.items(),
            load.unavailable(),
            truncated || load.truncated()));
  }

  private Optional<AiRunMaterial> loadFinding(UUID runId, String findingKey) {
    Optional<ModelFinding> target =
        queries.findings(runId).stream().filter(f -> findingKey.equals(f.key())).findFirst();
    if (target.isEmpty()) return Optional.empty();
    ModelFinding finding = target.get();
    boolean truncated = false;
    ModelFinding.Anchors anchors = finding.anchors();
    List<String> nodeAnchorKeys = anchors == null ? List.of() : safe(anchors.nodeKeys());
    List<String> edgeAnchorKeys = anchors == null ? List.of() : safe(anchors.edgeKeys());
    List<String> flowAnchorKeys = anchors == null ? List.of() : safe(anchors.flowKeys());
    if (nodeAnchorKeys.size() > MAX_ANCHOR_KEYS
        || edgeAnchorKeys.size() > MAX_ANCHOR_KEYS
        || flowAnchorKeys.size() > MAX_ANCHOR_FLOWS) {
      truncated = true;
    }
    List<AiRunMaterial.NodeData> nodes =
        loadNodes(runId, new LinkedHashSet<>(nodeAnchorKeys.subList(0, Math.min(MAX_ANCHOR_KEYS, nodeAnchorKeys.size()))));
    List<AiRunMaterial.EdgeData> edges =
        loadEdges(runId, new LinkedHashSet<>(edgeAnchorKeys.subList(0, Math.min(MAX_ANCHOR_KEYS, edgeAnchorKeys.size()))));
    List<AiRunMaterial.FlowData> flows = new ArrayList<>();
    for (String flowKey : flowAnchorKeys.subList(0, Math.min(MAX_ANCHOR_FLOWS, flowAnchorKeys.size()))) {
      Optional<ApiDtos.FlowDetail> detail = queries.flowDetail(runId, flowKey);
      if (detail.isEmpty()) continue;
      List<ApiDtos.FlowStepView> steps =
          detail.get().steps().size() > ANCHOR_FLOW_STEPS
              ? detail.get().steps().subList(0, ANCHOR_FLOW_STEPS)
              : detail.get().steps();
      boolean flowTruncated = detail.get().truncated() || detail.get().steps().size() > ANCHOR_FLOW_STEPS;
      if (flowTruncated) truncated = true;
      flows.add(flowData(detail.get(), steps, flowTruncated));
    }
    Set<String> evidenceIds = new TreeSet<>(safe(finding.evidenceIds()));
    addNodeEvidenceIds(evidenceIds, nodes);
    addEdgeEvidenceIds(evidenceIds, edges);
    EvidenceLoad load = loadEvidence(runId, evidenceIds);
    return Optional.of(
        new AiRunMaterial(
            nodes,
            edges,
            flows,
            List.of(finding),
            load.items(),
            load.unavailable(),
            truncated || load.truncated()));
  }

  private Optional<AiRunMaterial> loadQuestion(UUID runId) {
    Boolean exists =
        jdbc.sql("SELECT EXISTS (SELECT 1 FROM analysis_run WHERE id = :runId)")
            .param("runId", runId)
            .query(Boolean.class)
            .single();
    if (!Boolean.TRUE.equals(exists)) return Optional.empty();
    boolean truncated = false;
    List<ApiQueryRepository.ModuleHeader> modules = queries.modules(runId);
    if (modules.size() > MAX_OVERVIEW_MODULES) truncated = true;
    List<String> nodeKeys = new ArrayList<>();
    for (ApiQueryRepository.ModuleHeader header : modules.subList(0, Math.min(MAX_OVERVIEW_MODULES, modules.size()))) {
      nodeKeys.add(header.key());
    }
    List<ApiDtos.NodeSummary> destinations = queries.destinations(runId, MAX_OVERVIEW_DESTINATIONS + 1);
    if (destinations.size() > MAX_OVERVIEW_DESTINATIONS) {
      truncated = true;
      destinations = destinations.subList(0, MAX_OVERVIEW_DESTINATIONS);
    }
    for (ApiDtos.NodeSummary destination : destinations) nodeKeys.add(destination.key());
    List<AiRunMaterial.NodeData> nodes = loadNodes(runId, new LinkedHashSet<>(nodeKeys));
    List<ModelFinding> allFindings = queries.findings(runId);
    if (allFindings.size() > MAX_QUESTION_FINDINGS) truncated = true;
    List<ModelFinding> findings =
        allFindings.size() > MAX_QUESTION_FINDINGS
            ? allFindings.subList(0, MAX_QUESTION_FINDINGS)
            : allFindings;
    Set<String> evidenceIds = new TreeSet<>();
    addNodeEvidenceIds(evidenceIds, nodes);
    addFindingEvidenceIds(evidenceIds, findings);
    EvidenceLoad load = loadEvidence(runId, evidenceIds);
    return Optional.of(
        new AiRunMaterial(
            nodes,
            List.of(),
            List.of(),
            findings,
            load.items(),
            load.unavailable(),
            truncated || load.truncated()));
  }

  private AiRunMaterial.FlowData flowData(
      ApiDtos.FlowDetail detail, List<ApiDtos.FlowStepView> steps, boolean truncated) {
    List<AiRunMaterial.FlowStepData> mapped = new ArrayList<>(steps.size());
    for (ApiDtos.FlowStepView step : steps) {
      ApiDtos.FlowEdgeSummary via = step.viaEdge();
      mapped.add(
          new AiRunMaterial.FlowStepData(
              step.stepKey(),
              step.parentStepKey(),
              step.nodeKey(),
              step.node() == null ? null : step.node().kind(),
              step.node() == null ? null : step.node().name(),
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
    return new AiRunMaterial.FlowData(
        detail.key(),
        detail.entryNodeKey(),
        detail.scope(),
        detail.builderVersion(),
        truncated,
        mapped);
  }

  private List<AiRunMaterial.NodeData> moduleNodes(UUID runId, String moduleKey, int fetchLimit) {
    String sql =
        """
        SELECT n.node_key, n.kind, n.name, n.qualified_name, n.layer, n.derivation, n.confidence,
          n.metadata::text AS metadata_json,
          COALESCE((SELECT array_agg(ev.evidence_key ORDER BY ev.evidence_key)
            FROM node_evidence ne JOIN evidence ev ON ev.id = ne.evidence_id
            WHERE ne.node_id = n.id), ARRAY[]::varchar[]) AS evidence_ids
        FROM node n
        WHERE n.run_id = :runId
          AND (n.node_key = :moduleKey
            OR (n.module_key = :moduleKey
              AND n.kind IN ('type', 'ui_component', 'endpoint', 'table', 'external_service')))
        ORDER BY CASE WHEN n.node_key = :moduleKey THEN 0 ELSE 1 END, n.kind, n.node_key
        LIMIT :fetchLimit
        """;
    return jdbc.sql(sql)
        .param("runId", runId)
        .param("moduleKey", moduleKey)
        .param("fetchLimit", fetchLimit)
        .query((rs, rowNum) -> nodeData(rs))
        .list();
  }

  private List<AiRunMaterial.EdgeData> moduleEdges(UUID runId, String moduleKey, int fetchLimit) {
    String sql =
        """
        WITH visible AS (
          SELECT n.id, n.node_key
          FROM node n
          WHERE n.run_id = :runId
            AND (n.node_key = :moduleKey
              OR (n.module_key = :moduleKey
                AND n.kind IN ('type', 'ui_component', 'endpoint', 'table', 'external_service')))
        )
        SELECT e.edge_key, e.kind, f.node_key AS from_key, t.node_key AS to_key,
          e.discriminator, e.derivation, e.confidence, e.attributes::text AS attributes_json,
          COALESCE((SELECT array_agg(ev.evidence_key ORDER BY ev.evidence_key)
            FROM edge_evidence ee JOIN evidence ev ON ev.id = ee.evidence_id
            WHERE ee.edge_id = e.id), ARRAY[]::varchar[]) AS evidence_ids
        FROM edge e
        JOIN visible f ON f.id = e.from_node_id
        JOIN visible t ON t.id = e.to_node_id
        WHERE e.run_id = :runId
        ORDER BY CASE e.kind
          WHEN 'calls_external' THEN 1 WHEN 'writes' THEN 2 WHEN 'reads' THEN 3
          WHEN 'http_calls' THEN 4 WHEN 'maps_to' THEN 5 WHEN 'handled_by' THEN 6
          WHEN 'implements' THEN 7 WHEN 'extends' THEN 8 WHEN 'depends_on' THEN 9
          WHEN 'calls' THEN 10 WHEN 'renders' THEN 11 ELSE 50 END,
          e.edge_key
        LIMIT :fetchLimit
        """;
    return jdbc.sql(sql)
        .param("runId", runId)
        .param("moduleKey", moduleKey)
        .param("fetchLimit", fetchLimit)
        .query((rs, rowNum) -> edgeData(rs))
        .list();
  }

  private Optional<AiRunMaterial.EdgeData> loadEdge(UUID runId, String edgeKey) {
    String sql =
        """
        SELECT e.edge_key, e.kind, fn.node_key AS from_key, tn.node_key AS to_key,
          e.discriminator, e.derivation, e.confidence, e.attributes::text AS attributes_json,
          COALESCE((SELECT array_agg(ev.evidence_key ORDER BY ev.evidence_key)
            FROM edge_evidence ee JOIN evidence ev ON ev.id = ee.evidence_id
            WHERE ee.edge_id = e.id), ARRAY[]::varchar[]) AS evidence_ids
        FROM edge e
        JOIN node fn ON fn.id = e.from_node_id
        JOIN node tn ON tn.id = e.to_node_id
        WHERE e.run_id = :runId AND e.edge_key = :edgeKey
        """;
    List<AiRunMaterial.EdgeData> rows =
        jdbc.sql(sql)
            .param("runId", runId)
            .param("edgeKey", edgeKey)
            .query((rs, rowNum) -> edgeData(rs))
            .list();
    return rows.stream().findFirst();
  }

  private Optional<AiRunMaterial.NodeData> loadNode(UUID runId, String key) {
    Optional<ApiQueryRepository.NodeRow> row = queries.node(runId, key);
    if (row.isEmpty()) return Optional.empty();
    ApiQueryRepository.NodeRow n = row.get();
    List<String> evidenceIds = queries.nodeEvidence(runId, key).stream().map(ApiDtos.EvidenceView::id).toList();
    return Optional.of(
        new AiRunMaterial.NodeData(
            n.key(),
            n.kind(),
            n.name(),
            n.qualifiedName(),
            n.layer(),
            n.derivation(),
            n.confidence(),
            parseMap(n.metadataJson()),
            evidenceIds));
  }

  private List<AiRunMaterial.NodeData> loadNodes(UUID runId, Collection<String> keys) {
    List<AiRunMaterial.NodeData> result = new ArrayList<>();
    for (String key : new LinkedHashSet<>(keys)) {
      loadNode(runId, key).ifPresent(result::add);
    }
    return List.copyOf(result);
  }

  private List<AiRunMaterial.EdgeData> loadEdges(UUID runId, Collection<String> keys) {
    List<AiRunMaterial.EdgeData> result = new ArrayList<>();
    for (String key : new LinkedHashSet<>(keys)) {
      loadEdge(runId, key).ifPresent(result::add);
    }
    return List.copyOf(result);
  }

  private EvidenceLoad loadEvidence(UUID runId, Collection<String> candidateIds) {
    TreeSet<String> ids = new TreeSet<>();
    for (String id : candidateIds) {
      if (id != null && !id.isBlank()) ids.add(id);
    }
    List<AiRunMaterial.EvidenceData> items = new ArrayList<>();
    int unavailable = 0;
    boolean truncated = false;
    for (String id : ids) {
      if (items.size() >= MAX_EVIDENCE_SOURCES) {
        truncated = true;
        break;
      }
      Optional<AiRunMaterial.EvidenceData> loaded = loadEvidenceItem(runId, id);
      if (loaded.isPresent()) items.add(loaded.get());
      else unavailable++;
    }
    return new EvidenceLoad(List.copyOf(items), unavailable, truncated);
  }

  private Optional<AiRunMaterial.EvidenceData> loadEvidenceItem(UUID runId, String evidenceId) {
    Optional<ApiQueryRepository.EvidenceRow> rowOpt = queries.evidence(runId, evidenceId);
    if (rowOpt.isEmpty()) return Optional.empty();
    ApiQueryRepository.EvidenceRow row = rowOpt.get();
    if (SecretRedactor.isSensitivePath(row.path())) return Optional.empty();
    try {
      ApiDtos.Snippet snippet =
          snippets.snippet(runId, evidenceId, SNIPPET_CONTEXT_LINES, SNIPPET_MAX_LINES);
      List<AiRunMaterial.LineData> lines =
          snippet.lines().stream()
              .map(line -> new AiRunMaterial.LineData(line.line(), line.text()))
              .toList();
      return Optional.of(
          new AiRunMaterial.EvidenceData(
              row.id(),
              row.path(),
              row.startLine(),
              row.startCol(),
              row.endLine(),
              row.endCol(),
              row.sourceType(),
              lines));
    } catch (ApiException e) {
      return Optional.empty();
    }
  }

  private AiRunMaterial.NodeData nodeData(ResultSet rs) throws SQLException {
    return new AiRunMaterial.NodeData(
        rs.getString("node_key"),
        rs.getString("kind"),
        rs.getString("name"),
        rs.getString("qualified_name"),
        rs.getString("layer"),
        rs.getString("derivation"),
        rs.getString("confidence"),
        parseMap(rs.getString("metadata_json")),
        readStringArray(rs, "evidence_ids"));
  }

  private AiRunMaterial.EdgeData edgeData(ResultSet rs) throws SQLException {
    return new AiRunMaterial.EdgeData(
        rs.getString("edge_key"),
        rs.getString("kind"),
        rs.getString("from_key"),
        rs.getString("to_key"),
        rs.getString("discriminator"),
        rs.getString("derivation"),
        rs.getString("confidence"),
        parseMap(rs.getString("attributes_json")),
        readStringArray(rs, "evidence_ids"));
  }

  private Map<String, Object> parseMap(String json) {
    if (json == null || json.isBlank()) return new TreeMap<>();
    try {
      Map<String, Object> parsed =
          objectMapper.readValue(
              json,
              objectMapper
                  .getTypeFactory()
                  .constructMapType(TreeMap.class, String.class, Object.class));
      return parsed == null ? new TreeMap<>() : parsed;
    } catch (Exception e) {
      throw new IllegalStateException("JSON persistido inválido");
    }
  }

  private static List<String> readStringArray(ResultSet rs, String column) throws SQLException {
    Array array = rs.getArray(column);
    if (array == null) return List.of();
    Object raw = array.getArray();
    if (raw instanceof String[] strings) return List.copyOf(Arrays.asList(strings));
    if (raw instanceof Object[] values) {
      List<String> result = new ArrayList<>(values.length);
      for (Object value : values) {
        if (value != null) result.add(value.toString());
      }
      return List.copyOf(result);
    }
    return List.of();
  }

  private static boolean anchoredTo(
      ModelFinding finding,
      Set<String> nodeKeys,
      Set<String> edgeKeys,
      Set<String> flowKeys) {
    if (finding == null || finding.anchors() == null) return false;
    return intersects(finding.anchors().nodeKeys(), nodeKeys)
        || intersects(finding.anchors().edgeKeys(), edgeKeys)
        || intersects(finding.anchors().flowKeys(), flowKeys);
  }

  private static boolean intersects(List<String> values, Set<String> candidates) {
    if (values == null || candidates.isEmpty()) return false;
    for (String value : values) {
      if (value != null && candidates.contains(value)) return true;
    }
    return false;
  }

  private static void addNodeEvidenceIds(Set<String> target, List<AiRunMaterial.NodeData> nodes) {
    for (AiRunMaterial.NodeData node : nodes) target.addAll(safe(node.evidenceIds()));
  }

  private static void addEdgeEvidenceIds(Set<String> target, List<AiRunMaterial.EdgeData> edges) {
    for (AiRunMaterial.EdgeData edge : edges) target.addAll(safe(edge.evidenceIds()));
  }

  private static void addFindingEvidenceIds(Set<String> target, List<ModelFinding> findings) {
    for (ModelFinding finding : findings) target.addAll(safe(finding.evidenceIds()));
  }

  private static <T> Set<String> keys(List<T> items, java.util.function.Function<T, String> key) {
    Set<String> result = new LinkedHashSet<>();
    for (T item : items) {
      String value = key.apply(item);
      if (value != null) result.add(value);
    }
    return result;
  }

  private static List<String> safe(List<String> values) {
    return values == null ? List.of() : values;
  }

  private record EvidenceLoad(List<AiRunMaterial.EvidenceData> items, int unavailable, boolean truncated) {}
}
