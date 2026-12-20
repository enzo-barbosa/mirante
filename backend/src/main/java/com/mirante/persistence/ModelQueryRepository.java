package com.mirante.persistence;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Consultas SQL explícitas do modelo persistido usadas nos testes de integração e base da F2d. */
@Service
public class ModelQueryRepository {

  public record NodeRow(
      String key,
      String kind,
      String name,
      String layer,
      String derivation,
      String parentKey,
      String metadataJson) {}

  public record FlowStepRow(
      String stepKey,
      String nodeKey,
      String parentStepKey,
      String viaEdgeKey,
      int depth,
      int branchIndex,
      boolean primary,
      String cycleTargetStepKey) {}

  private final JdbcClient jdbc;
  private final ObjectMapper objectMapper;

  public ModelQueryRepository(JdbcClient jdbc, ObjectMapper objectMapper) {
    this.jdbc = jdbc;
    this.objectMapper = objectMapper;
  }

  public long countEvidence(UUID runId) {
    return count("SELECT count(*) FROM evidence WHERE run_id = :runId", runId);
  }

  public long countNodes(UUID runId) {
    return count("SELECT count(*) FROM node WHERE run_id = :runId", runId);
  }

  public long countEdges(UUID runId) {
    return count("SELECT count(*) FROM edge WHERE run_id = :runId", runId);
  }

  public long countNodeEvidence(UUID runId) {
    return count(
        "SELECT count(*) FROM node_evidence ne JOIN node n ON n.id = ne.node_id WHERE n.run_id = :runId",
        runId);
  }

  public long countEdgeEvidence(UUID runId) {
    return count(
        "SELECT count(*) FROM edge_evidence ee JOIN edge e ON e.id = ee.edge_id WHERE e.run_id = :runId",
        runId);
  }

  public long countFlows(UUID runId) {
    return count("SELECT count(*) FROM flow WHERE run_id = :runId", runId);
  }

  public long countFlowSteps(UUID runId) {
    return count(
        "SELECT count(*) FROM flow_step fs JOIN flow f ON f.id = fs.flow_id WHERE f.run_id = :runId",
        runId);
  }

  public long countDiagnostics(UUID runId) {
    return count("SELECT count(*) FROM diagnostic WHERE run_id = :runId", runId);
  }

  private long count(String sql, UUID runId) {
    Long count = jdbc.sql(sql).param("runId", runId).query(Long.class).single();
    return count == null ? 0 : count;
  }

  public Optional<NodeRow> node(UUID runId, String key) {
    String sql =
        """
        SELECT n.node_key, n.kind, n.name, n.layer, n.derivation, parent.node_key AS parent_key,
          n.metadata::text AS metadata_json
        FROM node n
        LEFT JOIN node parent ON parent.id = n.parent_id
        WHERE n.run_id = :runId AND n.node_key = :key
        """;
    List<NodeRow> rows =
        jdbc.sql(sql)
            .param("runId", runId)
            .param("key", key)
            .query(
                (rs, rowNum) ->
                    new NodeRow(
                        rs.getString("node_key"),
                        rs.getString("kind"),
                        rs.getString("name"),
                        rs.getString("layer"),
                        rs.getString("derivation"),
                        rs.getString("parent_key"),
                        rs.getString("metadata_json")))
            .list();
    return rows.stream().findFirst();
  }

  public List<String> searchNodeKeys(UUID runId, String term) {
    String escaped =
        term.toLowerCase(java.util.Locale.ROOT)
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_");
    return jdbc.sql(
            """
            SELECT node_key FROM node
            WHERE run_id = :runId AND search_text ILIKE :pattern ESCAPE '\\'
            ORDER BY node_key
            """)
        .param("runId", runId)
        .param("pattern", "%" + escaped + "%")
        .query(String.class)
        .list();
  }

  public List<String> edgeKinds(UUID runId) {
    return jdbc.sql(
            "SELECT kind FROM edge WHERE run_id = :runId ORDER BY kind, edge_key")
        .param("runId", runId)
        .query(String.class)
        .list();
  }

  public List<String> flowKeys(UUID runId) {
    return jdbc.sql("SELECT flow_key FROM flow WHERE run_id = :runId ORDER BY flow_key")
        .param("runId", runId)
        .query(String.class)
        .list();
  }

  public List<FlowStepRow> flowSteps(UUID runId, String flowKey) {
    String sql =
        """
        SELECT fs.step_key, n.node_key, parent.step_key AS parent_step_key,
          e.edge_key AS via_edge_key, fs.depth, fs.branch_index, fs.is_primary,
          cycle.step_key AS cycle_target_step_key
        FROM flow_step fs
        JOIN flow f ON f.id = fs.flow_id
        JOIN node n ON n.id = fs.node_id
        LEFT JOIN flow_step parent ON parent.id = fs.parent_step_id
        LEFT JOIN edge e ON e.id = fs.via_edge_id
        LEFT JOIN flow_step cycle ON cycle.id = fs.cycle_target_step_id
        WHERE f.run_id = :runId AND f.flow_key = :flowKey
        ORDER BY fs.id
        """;
    return jdbc.sql(sql)
        .param("runId", runId)
        .param("flowKey", flowKey)
        .query(
            (rs, rowNum) ->
                new FlowStepRow(
                    rs.getString("step_key"),
                    rs.getString("node_key"),
                    rs.getString("parent_step_key"),
                    rs.getString("via_edge_key"),
                    rs.getInt("depth"),
                    rs.getInt("branch_index"),
                    rs.getBoolean("is_primary"),
                    rs.getString("cycle_target_step_key")))
        .list();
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
          objectMapper.readValue(rows.get(0), objectMapper.getTypeFactory().constructMapType(TreeMap.class, String.class, Integer.class));
      return parsed;
    } catch (Exception e) {
      throw new IllegalStateException("coverage inválido no banco", e);
    }
  }
}
