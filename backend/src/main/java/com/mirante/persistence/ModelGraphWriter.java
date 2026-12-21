package com.mirante.persistence;

import com.mirante.model.ModelArtifact;
import com.mirante.model.ModelDiagnostic;
import com.mirante.model.ModelEdge;
import com.mirante.model.ModelEvidence;
import com.mirante.model.ModelFinding;
import com.mirante.model.ModelFlow;
import com.mirante.model.ModelFlowStep;
import com.mirante.model.ModelNode;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Persiste o modelo canônico no PostgreSQL via JdbcClient/SQL explícito, dentro da transação do chamador. */
@Service
public class ModelGraphWriter {

  private final JdbcClient jdbc;
  private final ObjectMapper objectMapper;

  public ModelGraphWriter(JdbcClient jdbc, ObjectMapper objectMapper) {
    this.jdbc = jdbc;
    this.objectMapper = objectMapper;
  }

  public void write(UUID runId, ModelArtifact model) {
    if (runId == null || model == null) throw new IllegalArgumentException("run/model ausentes");
    Map<String, Long> evidenceIds = insertEvidence(runId, model.evidence());
    Map<String, Long> nodeIds = insertNodes(runId, model.nodes());
    updateParents(runId, model.nodes(), nodeIds);
    insertNodeEvidence(model.nodes(), nodeIds, evidenceIds);
    Map<String, Long> edgeIds = insertEdges(runId, model.edges(), nodeIds);
    insertEdgeEvidence(model.edges(), edgeIds, evidenceIds);
    insertFlows(runId, model.flows(), nodeIds, edgeIds);
    insertFindings(runId, model.findings(), evidenceIds);
    insertDiagnostics(runId, model.diagnostics());
  }

  private void insertFindings(
      UUID runId, List<ModelFinding> findings, Map<String, Long> evidenceIds) {
    if (findings == null) return;
    for (ModelFinding finding : findings) {
      Long findingId =
          jdbc.sql(
                  """
                  INSERT INTO finding (run_id, finding_key, fingerprint, rule_id, rule_version,
                    category, confidence, title, summary, assumptions, verification, recommendation,
                    refutation, inputs)
                  VALUES (:runId, :findingKey, :fingerprint, :ruleId, :ruleVersion,
                    :category, :confidence, :title, :summary, CAST(:assumptions AS jsonb),
                    CAST(:verification AS jsonb), CAST(:recommendation AS jsonb),
                    CAST(:refutation AS jsonb), CAST(:inputs AS jsonb))
                  RETURNING id
                  """)
              .param("runId", runId)
              .param("findingKey", finding.key())
              .param("fingerprint", finding.key())
              .param("ruleId", finding.ruleId())
              .param("ruleVersion", finding.ruleVersion())
              .param("category", finding.category())
              .param("confidence", finding.confidence())
              .param("title", finding.title())
              .param("summary", finding.summary())
              .param("assumptions", json(finding.assumptions() == null ? List.of() : finding.assumptions()))
              .param("verification", json(finding.verification() == null ? List.of() : finding.verification()))
              .param("recommendation", json(finding.recommendation()))
              .param("refutation", json(finding.refutation() == null ? List.of() : finding.refutation()))
              .param("inputs", json(finding.inputs() == null ? Map.of() : finding.inputs()))
              .query(Long.class)
              .single();
      insertAnchors(findingId, finding.anchors());
      if (finding.evidenceIds() != null) {
        for (String evidenceKey : finding.evidenceIds()) {
          Long evidenceId = evidenceIds.get(evidenceKey);
          if (evidenceId == null) {
            throw new IllegalStateException("evidência de achado inexistente no modelo");
          }
          jdbc.sql("INSERT INTO finding_evidence (finding_id, evidence_id) VALUES (:findingId, :evidenceId)")
              .param("findingId", findingId)
              .param("evidenceId", evidenceId)
              .update();
        }
      }
    }
  }

  private void insertAnchors(long findingId, ModelFinding.Anchors anchors) {
    if (anchors == null) return;
    insertAnchorType(findingId, "node", anchors.nodeKeys());
    insertAnchorType(findingId, "edge", anchors.edgeKeys());
    insertAnchorType(findingId, "flow", anchors.flowKeys());
  }

  private void insertAnchorType(long findingId, String type, List<String> keys) {
    if (keys == null) return;
    int order = 0;
    for (String key : keys) {
      jdbc.sql(
              """
              INSERT INTO finding_anchor (finding_id, anchor_type, anchor_key, anchor_order)
              VALUES (:findingId, :anchorType, :anchorKey, :anchorOrder)
              """)
          .param("findingId", findingId)
          .param("anchorType", type)
          .param("anchorKey", key)
          .param("anchorOrder", order++)
          .update();
    }
  }

  private Map<String, Long> insertEvidence(UUID runId, List<ModelEvidence> evidence) {
    Map<String, Long> ids = new TreeMap<>();
    for (ModelEvidence item : evidence) {
      Long id =
          jdbc.sql(
                  """
                  INSERT INTO evidence (run_id, evidence_key, path, start_line, start_col, end_line,
                    end_col, source_type, producer_type, producer_id, producer_version, note)
                  VALUES (:runId, :key, :path, :startLine, :startCol, :endLine, :endCol,
                    :sourceType, :producerType, :producerId, :producerVersion, :note)
                  RETURNING id
                  """)
              .param("runId", runId)
              .param("key", item.id())
              .param("path", item.path())
              .param("startLine", item.startLine())
              .param("startCol", item.startCol())
              .param("endLine", item.endLine())
              .param("endCol", item.endCol())
              .param("sourceType", item.sourceType())
              .param("producerType", item.producerType())
              .param("producerId", item.producerId())
              .param("producerVersion", item.producerVersion())
              .param("note", item.note(), Types.VARCHAR)
              .query(Long.class)
              .single();
      ids.put(item.id(), id);
    }
    return ids;
  }

  private Map<String, Long> insertNodes(UUID runId, List<ModelNode> nodes) {
    Map<String, Long> ids = new TreeMap<>();
    for (ModelNode node : nodes) {
      String searchText = searchText(node);
      Long id =
          jdbc.sql(
                  """
                  INSERT INTO node (run_id, node_key, kind, name, qualified_name, language, module_key,
                    layer, derivation, confidence, metadata, search_text)
                  VALUES (:runId, :key, :kind, :name, :qualifiedName, :language, :moduleKey,
                    :layer, :derivation, :confidence, CAST(:metadata AS jsonb), :searchText)
                  RETURNING id
                  """)
              .param("runId", runId)
              .param("key", node.key())
              .param("kind", node.kind())
              .param("name", node.name())
              .param("qualifiedName", node.qualifiedName(), Types.VARCHAR)
              .param("language", node.language(), Types.VARCHAR)
              .param("moduleKey", node.moduleKey(), Types.VARCHAR)
              .param("layer", node.layer(), Types.VARCHAR)
              .param("derivation", node.derivation())
              .param("confidence", node.confidence(), Types.VARCHAR)
              .param("metadata", json(node.metadata() == null ? Map.of() : node.metadata()))
              .param("searchText", searchText)
              .query(Long.class)
              .single();
      ids.put(node.key(), id);
    }
    return ids;
  }

  private void updateParents(UUID runId, List<ModelNode> nodes, Map<String, Long> nodeIds) {
    for (ModelNode node : nodes) {
      if (node.parentKey() == null) continue;
      Long parentId = nodeIds.get(node.parentKey());
      if (parentId == null) {
        throw new IllegalStateException("parentKey inexistente no modelo");
      }
      jdbc.sql("UPDATE node SET parent_id = :parentId WHERE id = :id AND run_id = :runId")
          .param("parentId", parentId)
          .param("id", nodeIds.get(node.key()))
          .param("runId", runId)
          .update();
    }
  }

  private void insertNodeEvidence(
      List<ModelNode> nodes, Map<String, Long> nodeIds, Map<String, Long> evidenceIds) {
    for (ModelNode node : nodes) {
      Long nodeId = nodeIds.get(node.key());
      for (String evidenceKey : node.evidenceIds()) {
        Long evidenceId = evidenceIds.get(evidenceKey);
        if (evidenceId == null) throw new IllegalStateException("evidência de nó inexistente");
        jdbc.sql("INSERT INTO node_evidence (node_id, evidence_id) VALUES (:nodeId, :evidenceId)")
            .param("nodeId", nodeId)
            .param("evidenceId", evidenceId)
            .update();
      }
    }
  }

  private Map<String, Long> insertEdges(
      UUID runId, List<ModelEdge> edges, Map<String, Long> nodeIds) {
    Map<String, Long> ids = new TreeMap<>();
    for (ModelEdge edge : edges) {
      Long fromId = nodeIds.get(edge.fromKey());
      Long toId = nodeIds.get(edge.toKey());
      if (fromId == null || toId == null) {
        throw new IllegalStateException("relação referencia nó inexistente no modelo");
      }
      Long id =
          jdbc.sql(
                  """
                  INSERT INTO edge (run_id, edge_key, kind, from_node_id, to_node_id, discriminator,
                    derivation, confidence, heuristic_id, heuristic_version, attributes)
                  VALUES (:runId, :key, :kind, :fromId, :toId, :discriminator,
                    :derivation, :confidence, :heuristicId, :heuristicVersion, CAST(:attributes AS jsonb))
                  RETURNING id
                  """)
              .param("runId", runId)
              .param("key", edge.key())
              .param("kind", edge.kind())
              .param("fromId", fromId)
              .param("toId", toId)
              .param("discriminator", edge.discriminator())
              .param("derivation", edge.derivation())
              .param("confidence", edge.confidence(), Types.VARCHAR)
              .param("heuristicId", edge.heuristicId(), Types.VARCHAR)
              .param("heuristicVersion", edge.heuristicVersion(), Types.VARCHAR)
              .param("attributes", json(edge.attributes() == null ? Map.of() : edge.attributes()))
              .query(Long.class)
              .single();
      ids.put(edge.key(), id);
    }
    return ids;
  }

  private void insertEdgeEvidence(
      List<ModelEdge> edges, Map<String, Long> edgeIds, Map<String, Long> evidenceIds) {
    for (ModelEdge edge : edges) {
      Long edgeId = edgeIds.get(edge.key());
      for (String evidenceKey : edge.evidenceIds()) {
        Long evidenceId = evidenceIds.get(evidenceKey);
        if (evidenceId == null) throw new IllegalStateException("evidência de relação inexistente");
        jdbc.sql("INSERT INTO edge_evidence (edge_id, evidence_id) VALUES (:edgeId, :evidenceId)")
            .param("edgeId", edgeId)
            .param("evidenceId", evidenceId)
            .update();
      }
    }
  }

  private void insertFlows(
      UUID runId,
      List<ModelFlow> flows,
      Map<String, Long> nodeIds,
      Map<String, Long> edgeIds) {
    for (ModelFlow flow : flows) {
      Long entryId = nodeIds.get(flow.entryNodeKey());
      if (entryId == null) throw new IllegalStateException("fluxo sem nó de entrada");
      Long flowId =
          jdbc.sql(
                  """
                  INSERT INTO flow (run_id, flow_key, entry_node_id, scope, builder_version, truncated)
                  VALUES (:runId, :key, :entryId, :scope, :builderVersion, :truncated)
                  RETURNING id
                  """)
              .param("runId", runId)
              .param("key", flow.key())
              .param("entryId", entryId)
              .param("scope", flow.scope())
              .param("builderVersion", flow.builderVersion())
              .param("truncated", flow.truncated())
              .query(Long.class)
              .single();
      Map<String, Long> stepIds = new TreeMap<>();
      List<ModelFlowStep> steps = new ArrayList<>(flow.steps());
      for (ModelFlowStep step : steps) {
        Long nodeId = nodeIds.get(step.nodeKey());
        if (nodeId == null) throw new IllegalStateException("passo de fluxo sem nó");
        Long viaEdgeId = step.viaEdgeKey() == null ? null : edgeIds.get(step.viaEdgeKey());
        if (step.viaEdgeKey() != null && viaEdgeId == null) {
          throw new IllegalStateException("passo de fluxo sem aresta");
        }
        Long stepId =
            jdbc.sql(
                    """
                    INSERT INTO flow_step (flow_id, step_key, node_id, via_edge_id, depth, branch_index,
                      is_primary)
                    VALUES (:flowId, :stepKey, :nodeId, :viaEdgeId, :depth, :branchIndex, :isPrimary)
                    RETURNING id
                    """)
                .param("flowId", flowId)
                .param("stepKey", step.stepKey())
                .param("nodeId", nodeId)
                .param("viaEdgeId", viaEdgeId, Types.BIGINT)
                .param("depth", step.depth())
                .param("branchIndex", step.branchIndex())
                .param("isPrimary", step.isPrimary())
                .query(Long.class)
                .single();
        stepIds.put(step.stepKey(), stepId);
      }
      for (ModelFlowStep step : steps) {
        Long stepId = stepIds.get(step.stepKey());
        Long parentId = step.parentStepKey() == null ? null : stepIds.get(step.parentStepKey());
        if (step.parentStepKey() != null && parentId == null) {
          throw new IllegalStateException("passo pai inexistente");
        }
        Long cycleId =
            step.cycleTargetStepKey() == null ? null : stepIds.get(step.cycleTargetStepKey());
        if (step.cycleTargetStepKey() != null && cycleId == null) {
          throw new IllegalStateException("passo de ciclo inexistente");
        }
        jdbc.sql(
                """
                UPDATE flow_step SET parent_step_id = :parentId, cycle_target_step_id = :cycleId
                WHERE id = :id
                """)
            .param("parentId", parentId, Types.BIGINT)
            .param("cycleId", cycleId, Types.BIGINT)
            .param("id", stepId)
            .update();
      }
    }
  }

  private void insertDiagnostics(UUID runId, List<ModelDiagnostic> diagnostics) {
    for (ModelDiagnostic diagnostic : diagnostics) {
      jdbc.sql(
              """
              INSERT INTO diagnostic (run_id, code, severity, message, producer_id, producer_version,
                path, start_line, start_col, end_line, end_col, details)
              VALUES (:runId, :code, :severity, :message, :producerId, :producerVersion,
                :path, :startLine, :startCol, :endLine, :endCol, CAST(:details AS jsonb))
              """)
          .param("runId", runId)
          .param("code", diagnostic.code())
          .param("severity", diagnostic.severity())
          .param("message", diagnostic.message())
          .param("producerId", diagnostic.producerId())
          .param("producerVersion", diagnostic.producerVersion())
          .param("path", diagnostic.path(), Types.VARCHAR)
          .param("startLine", diagnostic.startLine(), Types.INTEGER)
          .param("startCol", diagnostic.startCol(), Types.INTEGER)
          .param("endLine", diagnostic.endLine(), Types.INTEGER)
          .param("endCol", diagnostic.endCol(), Types.INTEGER)
          .param("details", json(diagnostic.details() == null ? Map.of() : diagnostic.details()))
          .update();
    }
  }

  private static String searchText(ModelNode node) {
    String qualified = node.qualifiedName() == null ? "" : node.qualifiedName();
    return (node.name() + " " + qualified + " " + node.key()).toLowerCase(java.util.Locale.ROOT);
  }

  private String json(Object value) {
    try {
      return objectMapper.writeValueAsString(value);
    } catch (Exception e) {
      throw new IllegalArgumentException("falha ao serializar JSON do modelo", e);
    }
  }
}
