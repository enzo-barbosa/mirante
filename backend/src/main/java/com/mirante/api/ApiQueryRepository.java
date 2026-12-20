package com.mirante.api;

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
                  e.discriminator AS edge_discriminator, e.derivation AS edge_derivation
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
                  ApiDtos.EdgeSummary viaEdge =
                      viaEdgeKey == null
                          ? null
                          : new ApiDtos.EdgeSummary(
                              viaEdgeKey,
                              rs.getString("edge_kind"),
                              rs.getString("edge_from_key"),
                              rs.getString("edge_to_key"),
                              rs.getString("edge_discriminator"),
                              rs.getString("edge_derivation"));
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
