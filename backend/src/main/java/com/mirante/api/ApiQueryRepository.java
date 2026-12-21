package com.mirante.api;

import com.mirante.model.ModelFinding;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Consultas SQL explícitas, somente leitura, da API de consulta (F2d). */
@Repository
public class ApiQueryRepository {

  public record ModuleHeader(String key, String name, String qualifiedName) {}

  public record NodeAggregate(String moduleKey, String kind, String layer, int count) {}

  public record ModuleTypeRow(
      ApiDtos.NodeSummary node, String layer, String stereotype, int total) {}

  public record ExpandableType(long id, ApiDtos.NodeSummary node) {}

  public record NodeRow(
      String key,
      String kind,
      String name,
      String qualifiedName,
      String language,
      String moduleKey,
      String parentKey,
      String layer,
      String derivation,
      String confidence,
      String metadataJson) {}

  public record EvidenceRow(
      String id,
      String path,
      int startLine,
      int startCol,
      int endLine,
      int endCol,
      String sourceType,
      String producerType,
      String producerId,
      String producerVersion,
      String note) {}

  private record FlowHeader(
      long id,
      String key,
      String scope,
      String builderVersion,
      boolean truncated,
      ApiDtos.NodeSummary entryNode) {}

  private record FindingRow(
      String findingKey,
      String ruleId,
      String ruleVersion,
      String category,
      String confidence,
      String title,
      String summary,
      String assumptions,
      String verification,
      String recommendation,
      String refutation,
      String inputs) {}

  private record AnchorRow(String findingKey, String anchorType, String anchorKey) {}

  private record FindingEvidenceRow(String findingKey, String evidenceKey) {}

  private final JdbcClient jdbc;
  private final ObjectMapper objectMapper;

  public ApiQueryRepository(JdbcClient jdbc, ObjectMapper objectMapper) {
    this.jdbc = jdbc;
    this.objectMapper = objectMapper;
  }

  public Map<String, Integer> coverageMetrics(UUID runId) {
    List<String> rows =
        jdbc.sql("SELECT metrics::text FROM coverage WHERE run_id = :runId")
            .param("runId", runId)
            .query(String.class)
            .list();
    if (rows.isEmpty()) return Map.of();
    try {
      Map<String, Integer> parsed =
          objectMapper.readValue(
              rows.get(0),
              objectMapper
                  .getTypeFactory()
                  .constructMapType(TreeMap.class, String.class, Integer.class));
      return new TreeMap<>(parsed);
    } catch (Exception e) {
      throw new IllegalStateException("métricas de cobertura inválidas");
    }
  }

  public List<ModuleHeader> modules(UUID runId) {
    return jdbc.sql(
            """
            SELECT node_key, name, qualified_name
            FROM node
            WHERE run_id = :runId AND kind = 'module'
            ORDER BY node_key
            """)
        .param("runId", runId)
        .query(
            (rs, rowNum) ->
                new ModuleHeader(
                    rs.getString("node_key"),
                    rs.getString("name"),
                    rs.getString("qualified_name")))
        .list();
  }

  public List<NodeAggregate> nodeAggregates(UUID runId) {
    return jdbc.sql(
            """
            SELECT module_key, kind, layer, count(*)::int AS node_count
            FROM node
            WHERE run_id = :runId
            GROUP BY module_key, kind, layer
            ORDER BY module_key NULLS FIRST, kind, layer
            """)
        .param("runId", runId)
        .query(
            (rs, rowNum) ->
                new NodeAggregate(
                    rs.getString("module_key"),
                    rs.getString("kind"),
                    rs.getString("layer"),
                    rs.getInt("node_count")))
        .list();
  }

  public List<ApiDtos.NodeSummary> destinations(UUID runId, int fetchLimit) {
    return jdbc.sql(
            """
            SELECT node_key, kind, name, qualified_name, layer
            FROM node
            WHERE run_id = :runId AND kind IN ('table', 'external_service')
            ORDER BY kind, node_key
            LIMIT :fetchLimit
            """)
        .param("runId", runId)
        .param("fetchLimit", fetchLimit)
        .query((rs, rowNum) -> summary(rs))
        .list();
  }

  public List<ApiDtos.AggregatedEdge> aggregatedEdges(UUID runId, int fetchLimit) {
    return jdbc.sql(
            """
            WITH edge_groups AS (
              SELECT e.kind,
                CASE WHEN f.kind = 'module' THEN f.node_key
                     WHEN f.kind IN ('table', 'external_service') THEN NULL
                     ELSE f.module_key END AS from_key,
                CASE WHEN t.kind IN ('table', 'external_service', 'module') THEN t.node_key
                     ELSE t.module_key END AS to_key
              FROM edge e
              JOIN node f ON f.id = e.from_node_id
              JOIN node t ON t.id = e.to_node_id
              WHERE e.run_id = :runId
            )
            SELECT g.from_key, g.to_key, g.kind, count(*)::int AS edge_count
            FROM edge_groups g
            JOIN node fm ON fm.run_id = :runId AND fm.node_key = g.from_key
              AND fm.kind = 'module'
            JOIN node tt ON tt.run_id = :runId AND tt.node_key = g.to_key
              AND (tt.kind = 'module' OR tt.kind IN ('table', 'external_service'))
            WHERE g.from_key IS NOT NULL AND g.to_key IS NOT NULL
              AND g.from_key <> g.to_key
            GROUP BY g.from_key, g.to_key, g.kind
            ORDER BY g.from_key, g.to_key, g.kind
            LIMIT :fetchLimit
            """)
        .param("runId", runId)
        .param("fetchLimit", fetchLimit)
        .query(
            (rs, rowNum) ->
                new ApiDtos.AggregatedEdge(
                    rs.getString("from_key"),
                    rs.getString("to_key"),
                    rs.getString("kind"),
                    rs.getInt("edge_count")))
        .list();
  }

  public Optional<ApiDtos.NodeSummary> moduleSummary(UUID runId, String key) {
    return jdbc.sql(
            """
            SELECT node_key, kind, name, qualified_name, layer
            FROM node
            WHERE run_id = :runId AND node_key = :key AND kind = 'module'
            """)
        .param("runId", runId)
        .param("key", key)
        .query((rs, rowNum) -> summary(rs))
        .list()
        .stream()
        .findFirst();
  }

  public List<ModuleTypeRow> moduleTypes(UUID runId, String moduleKey, int limit) {
    return jdbc.sql(
            """
            WITH grouped AS (
              SELECT n.node_key, n.kind, n.name, n.qualified_name, n.layer,
                COALESCE(NULLIF(n.layer, ''), 'unknown') AS effective_layer,
                COALESCE(NULLIF(n.metadata->>'stereotype', ''), 'unknown')
                  AS effective_stereotype,
                row_number() OVER (
                  PARTITION BY COALESCE(NULLIF(n.layer, ''), 'unknown'),
                    COALESCE(NULLIF(n.metadata->>'stereotype', ''), 'unknown')
                  ORDER BY n.node_key
                ) AS rn,
                count(*) OVER (
                  PARTITION BY COALESCE(NULLIF(n.layer, ''), 'unknown'),
                    COALESCE(NULLIF(n.metadata->>'stereotype', ''), 'unknown')
                )::int AS total
              FROM node n
              WHERE n.run_id = :runId AND n.module_key = :moduleKey
                AND n.kind IN ('type', 'ui_component')
            )
            SELECT node_key, kind, name, qualified_name, layer, effective_layer,
              effective_stereotype, total
            FROM grouped
            WHERE rn <= :limit
            ORDER BY effective_layer, effective_stereotype, node_key
            """)
        .param("runId", runId)
        .param("moduleKey", moduleKey)
        .param("limit", limit)
        .query(
            (rs, rowNum) ->
                new ModuleTypeRow(
                    summary(rs),
                    rs.getString("effective_layer"),
                    rs.getString("effective_stereotype"),
                    rs.getInt("total")))
        .list();
  }

  public List<ApiDtos.NodeSummary> moduleSurrounding(
      UUID runId, String moduleKey, int fetchLimit) {
    return jdbc.sql(
            """
            SELECT node_key, kind, name, qualified_name, layer
            FROM node
            WHERE run_id = :runId AND module_key = :moduleKey
              AND kind IN ('endpoint', 'table', 'external_service')
            ORDER BY kind, node_key
            LIMIT :fetchLimit
            """)
        .param("runId", runId)
        .param("moduleKey", moduleKey)
        .param("fetchLimit", fetchLimit)
        .query((rs, rowNum) -> summary(rs))
        .list();
  }

  public Optional<ExpandableType> expandableType(
      UUID runId, String moduleKey, String key) {
    return jdbc.sql(
            """
            SELECT id, node_key, kind, name, qualified_name, layer
            FROM node
            WHERE run_id = :runId AND module_key = :moduleKey AND node_key = :key
              AND kind IN ('type', 'ui_component')
            """)
        .param("runId", runId)
        .param("moduleKey", moduleKey)
        .param("key", key)
        .query(
            (rs, rowNum) ->
                new ExpandableType(
                    rs.getLong("id"),
                    new ApiDtos.NodeSummary(
                        rs.getString("node_key"),
                        rs.getString("kind"),
                        rs.getString("name"),
                        rs.getString("qualified_name"),
                        rs.getString("layer"))))
        .list()
        .stream()
        .findFirst();
  }

  public List<ApiDtos.NodeSummary> childFunctions(
      UUID runId, long parentId, int fetchLimit) {
    return jdbc.sql(
            """
            SELECT node_key, kind, name, qualified_name, layer
            FROM node
            WHERE run_id = :runId AND parent_id = :parentId AND kind = 'function'
            ORDER BY node_key
            LIMIT :fetchLimit
            """)
        .param("runId", runId)
        .param("parentId", parentId)
        .param("fetchLimit", fetchLimit)
        .query((rs, rowNum) -> summary(rs))
        .list();
  }

  public int childFunctionCount(UUID runId, long parentId) {
    Integer count =
        jdbc.sql(
                """
                SELECT count(*)::int
                FROM node
                WHERE run_id = :runId AND parent_id = :parentId AND kind = 'function'
                """)
            .param("runId", runId)
            .param("parentId", parentId)
            .query(Integer.class)
            .single();
    return count == null ? 0 : count;
  }

  public List<ApiDtos.EdgeSummary> moduleEdges(
      UUID runId, String moduleKey, Long expandId, int fetchLimit) {
    String expandClause = expandId == null ? "" : " OR (n.parent_id = :expandId)";
    String sql =
        """
        WITH visible AS (
          SELECT n.id, n.node_key
          FROM node n
          WHERE n.run_id = :runId
            AND (
              (n.module_key = :moduleKey
                AND n.kind IN ('type', 'ui_component', 'endpoint', 'table', 'external_service'))
              %s
            )
        )
        SELECT e.edge_key, e.kind, f.node_key AS from_key, t.node_key AS to_key,
          e.discriminator, e.derivation
        FROM edge e
        JOIN visible f ON f.id = e.from_node_id
        JOIN visible t ON t.id = e.to_node_id
        WHERE e.run_id = :runId
        ORDER BY CASE e.kind
          WHEN 'calls_external' THEN 1
          WHEN 'writes' THEN 2
          WHEN 'reads' THEN 3
          WHEN 'http_calls' THEN 4
          WHEN 'maps_to' THEN 5
          WHEN 'handled_by' THEN 6
          WHEN 'implements' THEN 7
          WHEN 'extends' THEN 8
          WHEN 'depends_on' THEN 9
          WHEN 'calls' THEN 10
          WHEN 'renders' THEN 11
          ELSE 50 END,
          e.edge_key
        LIMIT :fetchLimit
        """
            .formatted(expandClause);
    var spec =
        jdbc.sql(sql)
            .param("runId", runId)
            .param("moduleKey", moduleKey)
            .param("fetchLimit", fetchLimit);
    if (expandId != null) spec = spec.param("expandId", expandId);
    return spec.query(
            (rs, rowNum) ->
                new ApiDtos.EdgeSummary(
                    rs.getString("edge_key"),
                    rs.getString("kind"),
                    rs.getString("from_key"),
                    rs.getString("to_key"),
                    rs.getString("discriminator"),
                    rs.getString("derivation")))
        .list();
  }

  public Optional<NodeRow> node(UUID runId, String key) {
    List<NodeRow> rows =
        jdbc.sql(
                """
                SELECT n.node_key, n.kind, n.name, n.qualified_name, n.language, n.module_key,
                  parent.node_key AS parent_key, n.layer, n.derivation, n.confidence,
                  n.metadata::text AS metadata_json
                FROM node n
                LEFT JOIN node parent ON parent.id = n.parent_id
                WHERE n.run_id = :runId AND n.node_key = :key
                """)
            .param("runId", runId)
            .param("key", key)
            .query(
                (rs, rowNum) ->
                    new NodeRow(
                        rs.getString("node_key"),
                        rs.getString("kind"),
                        rs.getString("name"),
                        rs.getString("qualified_name"),
                        rs.getString("language"),
                        rs.getString("module_key"),
                        rs.getString("parent_key"),
                        rs.getString("layer"),
                        rs.getString("derivation"),
                        rs.getString("confidence"),
                        rs.getString("metadata_json")))
            .list();
    return rows.stream().findFirst();
  }

  public List<ApiDtos.EvidenceView> nodeEvidence(UUID runId, String key) {
    return jdbc.sql(
            """
            SELECT ev.evidence_key, ev.path, ev.start_line, ev.start_col, ev.end_line, ev.end_col,
              ev.source_type, ev.producer_type, ev.producer_id, ev.producer_version, ev.note
            FROM node_evidence ne
            JOIN node n ON n.id = ne.node_id
            JOIN evidence ev ON ev.id = ne.evidence_id
            WHERE n.run_id = :runId AND n.node_key = :key
            ORDER BY ev.evidence_key
            """)
        .param("runId", runId)
        .param("key", key)
        .query(
            (rs, rowNum) ->
                new ApiDtos.EvidenceView(
                    rs.getString("evidence_key"),
                    rs.getString("path"),
                    rs.getInt("start_line"),
                    rs.getInt("start_col"),
                    rs.getInt("end_line"),
                    rs.getInt("end_col"),
                    rs.getString("source_type"),
                    rs.getString("producer_type"),
                    rs.getString("producer_id"),
                    rs.getString("producer_version"),
                    rs.getString("note")))
        .list();
  }

  public Optional<Long> nodeId(UUID runId, String key) {
    List<Long> rows =
        jdbc.sql("SELECT id FROM node WHERE run_id = :runId AND node_key = :key")
            .param("runId", runId)
            .param("key", key)
            .query(Long.class)
            .list();
    return rows.stream().findFirst();
  }

  public boolean ownsRun(UUID runId, UUID userId) {
    if (runId == null || userId == null) return false;
    Long count =
        jdbc.sql(
                """
                SELECT count(*)
                FROM analysis_run ar
                JOIN snapshot s ON s.id = ar.snapshot_id
                JOIN project p ON p.id = s.project_id
                WHERE ar.id = :runId AND p.owner_id = :userId
                """)
            .param("runId", runId)
            .param("userId", userId)
            .query(Long.class)
            .single();
    return count != null && count > 0;
  }

  public List<ApiDtos.NeighborItem> neighbors(
      UUID runId, long nodeId, String direction, String kind, int fetchLimit) {
    String kindFilter = kind == null ? "" : " AND e.kind = :kind";
    String sources;
    if ("out".equals(direction)) {
      sources =
          "SELECT e.id AS edge_id, 'out'::text AS direction, e.to_node_id AS neighbor_node_id "
              + "FROM edge e WHERE e.run_id = :runId AND e.from_node_id = :nodeId"
              + kindFilter;
    } else if ("in".equals(direction)) {
      sources =
          "SELECT e.id AS edge_id, 'in'::text AS direction, e.from_node_id AS neighbor_node_id "
              + "FROM edge e WHERE e.run_id = :runId AND e.to_node_id = :nodeId"
              + kindFilter;
    } else {
      sources =
          "SELECT e.id AS edge_id, 'out'::text AS direction, e.to_node_id AS neighbor_node_id "
              + "FROM edge e WHERE e.run_id = :runId AND e.from_node_id = :nodeId"
              + kindFilter
              + " UNION ALL "
              + "SELECT e.id AS edge_id, 'in'::text AS direction, e.from_node_id AS neighbor_node_id "
              + "FROM edge e WHERE e.run_id = :runId AND e.to_node_id = :nodeId "
              + "AND e.from_node_id <> :nodeId"
              + kindFilter;
    }
    String sql =
        """
        SELECT nb.direction, e.edge_key, e.kind AS edge_kind, fn.node_key AS from_key,
          tn.node_key AS to_key, e.discriminator, e.derivation, e.confidence, e.heuristic_id,
          e.heuristic_version, e.attributes::text AS attributes_json,
          COALESCE((SELECT array_agg(ev.evidence_key ORDER BY ev.evidence_key)
                    FROM edge_evidence ee
                    JOIN evidence ev ON ev.id = ee.evidence_id
                    WHERE ee.edge_id = e.id), ARRAY[]::varchar[]) AS evidence_ids,
          neighbor.node_key AS neighbor_key, neighbor.kind AS neighbor_kind,
          neighbor.name AS neighbor_name, neighbor.qualified_name AS neighbor_qualified_name,
          neighbor.layer AS neighbor_layer
        FROM (%s) nb
        JOIN edge e ON e.id = nb.edge_id
        JOIN node fn ON fn.id = e.from_node_id
        JOIN node tn ON tn.id = e.to_node_id
        JOIN node neighbor ON neighbor.id = nb.neighbor_node_id
        ORDER BY e.edge_key
        LIMIT :fetchLimit
        """
            .formatted(sources);
    var spec =
        jdbc.sql(sql)
            .param("runId", runId)
            .param("nodeId", nodeId)
            .param("fetchLimit", fetchLimit);
    if (kind != null) spec = spec.param("kind", kind);
    return spec.query(
            (rs, rowNum) ->
                new ApiDtos.NeighborItem(
                    rs.getString("direction"),
                    neighborSummary(rs),
                    edgeView(rs)))
        .list();
  }

  public List<ApiDtos.FlowSummary> flows(UUID runId) {
    return jdbc.sql(
            """
            SELECT f.flow_key, f.scope, f.builder_version, f.truncated,
              n.node_key, n.kind, n.name, n.qualified_name, n.layer,
              (SELECT count(*)::int FROM flow_step fs WHERE fs.flow_id = f.id) AS step_count
            FROM flow f
            JOIN node n ON n.id = f.entry_node_id
            WHERE f.run_id = :runId
            ORDER BY f.flow_key
            """)
        .param("runId", runId)
        .query(
            (rs, rowNum) ->
                new ApiDtos.FlowSummary(
                    rs.getString("flow_key"),
                    rs.getString("node_key"),
                    rs.getString("scope"),
                    rs.getString("builder_version"),
                    rs.getBoolean("truncated"),
                    rs.getInt("step_count"),
                    new ApiDtos.NodeSummary(
                        rs.getString("node_key"),
                        rs.getString("kind"),
                        rs.getString("name"),
                        rs.getString("qualified_name"),
                        rs.getString("layer"))))
        .list();
  }

  public Optional<ApiDtos.FlowDetail> flowDetail(UUID runId, String flowKey) {
    List<FlowHeader> headers =
        jdbc.sql(
                """
                SELECT f.id, f.flow_key, f.scope, f.builder_version, f.truncated,
                  n.node_key, n.kind, n.name, n.qualified_name, n.layer
                FROM flow f
                JOIN node n ON n.id = f.entry_node_id
                WHERE f.run_id = :runId AND f.flow_key = :flowKey
                """)
            .param("runId", runId)
            .param("flowKey", flowKey)
            .query(
                (rs, rowNum) ->
                    new FlowHeader(
                        rs.getLong("id"),
                        rs.getString("flow_key"),
                        rs.getString("scope"),
                        rs.getString("builder_version"),
                        rs.getBoolean("truncated"),
                        new ApiDtos.NodeSummary(
                            rs.getString("node_key"),
                            rs.getString("kind"),
                            rs.getString("name"),
                            rs.getString("qualified_name"),
                            rs.getString("layer"))))
            .list();
    if (headers.isEmpty()) return Optional.empty();
    FlowHeader header = headers.get(0);
    List<ApiDtos.FlowStepView> steps =
        jdbc.sql(
                """
                SELECT fs.step_key, parent.step_key AS parent_step_key, n.node_key,
                  e.edge_key AS via_edge_key, fs.depth, fs.branch_index, fs.is_primary,
                  cycle.step_key AS cycle_target_step_key,
                  n.kind AS node_kind, n.name AS node_name,
                  n.qualified_name AS node_qualified_name, n.layer AS node_layer,
                  e.kind AS edge_kind, fn.node_key AS edge_from_key, tn.node_key AS edge_to_key,
                  e.discriminator AS edge_discriminator, e.derivation AS edge_derivation,
                  e.attributes::text AS edge_attributes_json
                FROM flow_step fs
                JOIN node n ON n.id = fs.node_id
                LEFT JOIN flow_step parent ON parent.id = fs.parent_step_id
                LEFT JOIN edge e ON e.id = fs.via_edge_id
                LEFT JOIN node fn ON fn.id = e.from_node_id
                LEFT JOIN node tn ON tn.id = e.to_node_id
                LEFT JOIN flow_step cycle ON cycle.id = fs.cycle_target_step_id
                WHERE fs.flow_id = :flowId
                ORDER BY fs.id
                """)
            .param("flowId", header.id())
            .query(
                (rs, rowNum) -> {
                  String viaEdgeKey = rs.getString("via_edge_key");
                  ApiDtos.FlowEdgeSummary viaEdge =
                      viaEdgeKey == null
                          ? null
                          : new ApiDtos.FlowEdgeSummary(
                              viaEdgeKey,
                              rs.getString("edge_kind"),
                              rs.getString("edge_from_key"),
                              rs.getString("edge_to_key"),
                              rs.getString("edge_discriminator"),
                              rs.getString("edge_derivation"),
                              parseJson(rs.getString("edge_attributes_json")));
                  return new ApiDtos.FlowStepView(
                      rs.getString("step_key"),
                      rs.getString("parent_step_key"),
                      rs.getString("node_key"),
                      viaEdgeKey,
                      rs.getInt("depth"),
                      rs.getInt("branch_index"),
                      rs.getBoolean("is_primary"),
                      rs.getString("cycle_target_step_key"),
                      new ApiDtos.NodeSummary(
                          rs.getString("node_key"),
                          rs.getString("node_kind"),
                          rs.getString("node_name"),
                          rs.getString("node_qualified_name"),
                          rs.getString("node_layer")),
                      viaEdge);
                })
            .list();
    return Optional.of(
        new ApiDtos.FlowDetail(
            header.key(),
            header.entryNode().key(),
            header.scope(),
            header.builderVersion(),
            header.truncated(),
            steps.size(),
            header.entryNode(),
            steps));
  }

  public List<ApiDtos.NodeSummary> search(UUID runId, String term, int fetchLimit) {
    String escaped =
        term.toLowerCase(Locale.ROOT)
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_");
    return jdbc.sql(
            """
            SELECT node_key, kind, name, qualified_name, layer
            FROM node
            WHERE run_id = :runId AND search_text ILIKE :pattern ESCAPE '\\'
            ORDER BY name, node_key
            LIMIT :fetchLimit
            """)
        .param("runId", runId)
        .param("pattern", "%" + escaped + "%")
        .param("fetchLimit", fetchLimit)
        .query(
            (rs, rowNum) ->
                new ApiDtos.NodeSummary(
                    rs.getString("node_key"),
                    rs.getString("kind"),
                    rs.getString("name"),
                    rs.getString("qualified_name"),
                    rs.getString("layer")))
        .list();
  }

  public Optional<EvidenceRow> evidence(UUID runId, String evidenceId) {
    List<EvidenceRow> rows =
        jdbc.sql(
                """
                SELECT evidence_key, path, start_line, start_col, end_line, end_col,
                  source_type, producer_type, producer_id, producer_version, note
                FROM evidence
                WHERE run_id = :runId AND evidence_key = :evidenceId
                """)
            .param("runId", runId)
            .param("evidenceId", evidenceId)
            .query(
                (rs, rowNum) ->
                    new EvidenceRow(
                        rs.getString("evidence_key"),
                        rs.getString("path"),
                        rs.getInt("start_line"),
                        rs.getInt("start_col"),
                        rs.getInt("end_line"),
                        rs.getInt("end_col"),
                        rs.getString("source_type"),
                        rs.getString("producer_type"),
                        rs.getString("producer_id"),
                        rs.getString("producer_version"),
                        rs.getString("note")))
            .list();
    return rows.stream().findFirst();
  }

  public List<ModelFinding> findings(UUID runId) {
    List<FindingRow> rows =
        jdbc.sql(
                """
                SELECT finding_key, rule_id, rule_version, category, confidence, title, summary,
                  assumptions::text AS assumptions, verification::text AS verification,
                  recommendation::text AS recommendation, refutation::text AS refutation,
                  inputs::text AS inputs
                FROM finding
                WHERE run_id = :runId
                ORDER BY rule_id, finding_key
                """)
            .param("runId", runId)
            .query(
                (rs, rowNum) ->
                    new FindingRow(
                        rs.getString("finding_key"),
                        rs.getString("rule_id"),
                        rs.getString("rule_version"),
                        rs.getString("category"),
                        rs.getString("confidence"),
                        rs.getString("title"),
                        rs.getString("summary"),
                        rs.getString("assumptions"),
                        rs.getString("verification"),
                        rs.getString("recommendation"),
                        rs.getString("refutation"),
                        rs.getString("inputs")))
            .list();
    if (rows.isEmpty()) return List.of();
    Map<String, List<String>> nodeAnchors = new TreeMap<>();
    Map<String, List<String>> edgeAnchors = new TreeMap<>();
    Map<String, List<String>> flowAnchors = new TreeMap<>();
    List<AnchorRow> anchors =
        jdbc.sql(
                """
                SELECT f.finding_key, a.anchor_type, a.anchor_key
                FROM finding f
                JOIN finding_anchor a ON a.finding_id = f.id
                WHERE f.run_id = :runId
                ORDER BY f.finding_key, a.anchor_type, a.anchor_order, a.anchor_key
                """)
            .param("runId", runId)
            .query(
                (rs, rowNum) ->
                    new AnchorRow(
                        rs.getString("finding_key"),
                        rs.getString("anchor_type"),
                        rs.getString("anchor_key")))
            .list();
    for (AnchorRow anchor : anchors) {
      Map<String, List<String>> target =
          switch (anchor.anchorType()) {
            case "node" -> nodeAnchors;
            case "edge" -> edgeAnchors;
            case "flow" -> flowAnchors;
            default -> null;
          };
      if (target != null) {
        target.computeIfAbsent(anchor.findingKey(), ignored -> new ArrayList<>()).add(anchor.anchorKey());
      }
    }
    Map<String, List<String>> evidenceIds = new TreeMap<>();
    List<FindingEvidenceRow> links =
        jdbc.sql(
                """
                SELECT f.finding_key, e.evidence_key
                FROM finding f
                JOIN finding_evidence fe ON fe.finding_id = f.id
                JOIN evidence e ON e.id = fe.evidence_id
                WHERE f.run_id = :runId
                ORDER BY f.finding_key, e.evidence_key
                """)
            .param("runId", runId)
            .query(
                (rs, rowNum) ->
                    new FindingEvidenceRow(rs.getString("finding_key"), rs.getString("evidence_key")))
            .list();
    for (FindingEvidenceRow link : links) {
      evidenceIds.computeIfAbsent(link.findingKey(), ignored -> new ArrayList<>()).add(link.evidenceKey());
    }
    List<ModelFinding> result = new ArrayList<>();
    for (FindingRow row : rows) {
      result.add(
          new ModelFinding(
              row.findingKey(),
              row.ruleId(),
              row.ruleVersion(),
              row.category(),
              row.confidence(),
              row.title(),
              row.summary(),
              new ModelFinding.Anchors(
                  List.copyOf(nodeAnchors.getOrDefault(row.findingKey(), List.of())),
                  List.copyOf(edgeAnchors.getOrDefault(row.findingKey(), List.of())),
                  List.copyOf(flowAnchors.getOrDefault(row.findingKey(), List.of()))),
              List.copyOf(evidenceIds.getOrDefault(row.findingKey(), List.of())),
              parseStringList(row.assumptions()),
              parseStringList(row.verification()),
              parseRecommendation(row.recommendation()),
              parseStringList(row.refutation()),
              parseObject(row.inputs())));
    }
    return List.copyOf(result);
  }

  private List<String> parseStringList(String json) {
    JsonNode node = parseJson(json);
    if (node == null || !node.isArray()) return List.of();
    List<String> values = new ArrayList<>();
    for (JsonNode item : node) {
      if (item.isString()) values.add(item.asString());
    }
    return List.copyOf(values);
  }

  private ModelFinding.Recommendation parseRecommendation(String json) {
    JsonNode node = parseJson(json);
    List<String> risks = new ArrayList<>();
    JsonNode riskNode = node.path("risks");
    if (riskNode.isArray()) {
      for (JsonNode item : riskNode) {
        if (item.isString()) risks.add(item.asString());
      }
    }
    return new ModelFinding.Recommendation(
        node.path("action").asString(""),
        node.path("expectedBenefit").asString(""),
        List.copyOf(risks));
  }

  private Map<String, Object> parseObject(String json) {
    JsonNode node = parseJson(json);
    if (node == null || !node.isObject()) return Map.of();
    Object value = toJava(node);
    if (!(value instanceof Map<?, ?> map)) return Map.of();
    Map<String, Object> result = new TreeMap<>();
    for (Map.Entry<?, ?> entry : map.entrySet()) {
      result.put(String.valueOf(entry.getKey()), entry.getValue());
    }
    return result;
  }

  private Object toJava(JsonNode node) throws IllegalStateException {
    if (node == null || node.isNull()) return null;
    if (node.isObject()) {
      Map<String, Object> map = new TreeMap<>();
      for (Map.Entry<String, JsonNode> property : node.properties()) {
        map.put(property.getKey(), toJava(property.getValue()));
      }
      return map;
    }
    if (node.isArray()) {
      List<Object> list = new ArrayList<>();
      for (JsonNode item : node) list.add(toJava(item));
      return list;
    }
    if (node.isString()) return node.asString();
    if (node.isBoolean()) return node.asBoolean();
    if (node.isIntegralNumber()) return node.asLong();
    if (node.isNumber()) return node.asDouble();
    return node.asString();
  }

  public Optional<String> snapshotRoot(UUID runId) {
    List<String> rows =
        jdbc.sql(
                """
                SELECT s.root_path
                FROM analysis_run ar
                JOIN snapshot s ON s.id = ar.snapshot_id
                WHERE ar.id = :runId
                """)
            .param("runId", runId)
            .query(String.class)
            .list();
    return rows.stream().findFirst();
  }

  private ApiDtos.EdgeView edgeView(ResultSet rs) throws SQLException {
    return new ApiDtos.EdgeView(
        rs.getString("edge_key"),
        rs.getString("edge_kind"),
        rs.getString("from_key"),
        rs.getString("to_key"),
        rs.getString("discriminator"),
        rs.getString("derivation"),
        rs.getString("confidence"),
        rs.getString("heuristic_id"),
        rs.getString("heuristic_version"),
        parseJson(rs.getString("attributes_json")),
        stringArray(rs, "evidence_ids"));
  }

  private static ApiDtos.NodeSummary neighborSummary(ResultSet rs) throws SQLException {
    return new ApiDtos.NodeSummary(
        rs.getString("neighbor_key"),
        rs.getString("neighbor_kind"),
        rs.getString("neighbor_name"),
        rs.getString("neighbor_qualified_name"),
        rs.getString("neighbor_layer"));
  }

  private static ApiDtos.NodeSummary summary(ResultSet rs) throws SQLException {
    return new ApiDtos.NodeSummary(
        rs.getString("node_key"),
        rs.getString("kind"),
        rs.getString("name"),
        rs.getString("qualified_name"),
        rs.getString("layer"));
  }

  private JsonNode parseJson(String value) {
    try {
      return objectMapper.readTree(value == null || value.isBlank() ? "{}" : value);
    } catch (Exception e) {
      throw new IllegalStateException("JSON persistido inválido");
    }
  }

  private static List<String> stringArray(ResultSet rs, String column) throws SQLException {
    Array array = rs.getArray(column);
    if (array == null) return List.of();
    Object raw = array.getArray();
    if (raw instanceof String[] strings) return List.copyOf(Arrays.asList(strings));
    if (raw instanceof Object[] values) {
      List<String> items = new ArrayList<>(values.length);
      for (Object item : values) {
        if (item != null) items.add(item.toString());
      }
      return List.copyOf(items);
    }
    return List.of();
  }
}
