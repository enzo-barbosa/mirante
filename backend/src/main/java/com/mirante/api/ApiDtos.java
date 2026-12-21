package com.mirante.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import com.mirante.model.ModelFinding;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** DTOs públicos da API HTTP de consulta (F2d), sempre em camelCase. */
public final class ApiDtos {

  private ApiDtos() {}

  public record ErrorResponse(ErrorBody error) {}

  public record ErrorBody(String code, String message) {}

  public record CoverageView(Map<String, Integer> metrics) {}

  public record RunSummary(
      UUID runId,
      String status,
      String stage,
      int progress,
      Map<String, Object> versions,
      Map<String, Object> summary,
      CoverageView coverage) {}

  public record RunErrorView(String code, String message) {}

  public record RunStatusView(
      UUID runId,
      String status,
      String stage,
      int progress,
      RunErrorView error,
      Instant createdAt,
      Instant startedAt,
      Instant finishedAt,
      Instant updatedAt) {}

  public record NodeSummary(
      String key, String kind, String name, String qualifiedName, String layer) {}

  public record EvidenceView(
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

  public record NodeDetail(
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
      JsonNode metadata,
      List<EvidenceView> evidence) {}

  public record Totals(
      int nodes,
      int types,
      int functions,
      int endpoints,
      int tables,
      int externalServices,
      int unresolved) {}

  public record ModuleOverview(
      String key,
      String name,
      String qualifiedName,
      Totals totals,
      Map<String, Integer> byKind,
      Map<String, Integer> byLayer) {}

  public record AggregatedEdge(String fromKey, String toKey, String kind, int count) {}

  public record Overview(
      List<ModuleOverview> modules,
      Totals totals,
      Map<String, Integer> byKind,
      Map<String, Integer> byLayer,
      List<NodeSummary> destinations,
      boolean destinationsTruncated,
      List<AggregatedEdge> aggregatedEdges,
      boolean aggregatedEdgesTruncated) {}

  public record ModuleTypeGroup(
      String layer,
      String stereotype,
      int count,
      boolean truncated,
      List<NodeSummary> nodes) {}

  public record ExpandedFunctions(
      String typeKey, int total, boolean truncated, List<NodeSummary> items) {}

  public record ModuleMap(
      NodeSummary module,
      List<ModuleTypeGroup> groups,
      List<NodeSummary> surrounding,
      boolean surroundingTruncated,
      ExpandedFunctions expandedFunctions,
      List<EdgeSummary> edges,
      boolean edgesTruncated) {}

  public record EdgeView(
      String key,
      String kind,
      String fromKey,
      String toKey,
      String discriminator,
      String derivation,
      String confidence,
      String heuristicId,
      String heuristicVersion,
      JsonNode attributes,
      List<String> evidenceIds) {}

  public record EdgeSummary(
      String key,
      String kind,
      String fromKey,
      String toKey,
      String discriminator,
      String derivation) {}

  public record NeighborItem(String direction, NodeSummary neighbor, EdgeView edge) {}

  public record Neighbors(
      String nodeKey,
      String direction,
      String kind,
      int limit,
      boolean truncated,
      List<NeighborItem> items) {}

  public record FlowSummary(
      String key,
      String entryNodeKey,
      String scope,
      String builderVersion,
      boolean truncated,
      int stepCount,
      NodeSummary entryNode) {}

  public record Flows(int total, List<FlowSummary> items) {}

  public record FlowEdgeSummary(
      String key,
      String kind,
      String fromKey,
      String toKey,
      String discriminator,
      String derivation,
      JsonNode attributes) {}

  public record FlowStepView(
      String stepKey,
      String parentStepKey,
      String nodeKey,
      String viaEdgeKey,
      int depth,
      int branchIndex,
      boolean isPrimary,
      String cycleTargetStepKey,
      NodeSummary node,
      FlowEdgeSummary viaEdge) {}

  public record FlowDetail(
      String key,
      String entryNodeKey,
      String scope,
      String builderVersion,
      boolean truncated,
      int stepCount,
      NodeSummary entryNode,
      List<FlowStepView> steps) {}

  public record SearchResult(
      String q, int limit, boolean truncated, List<NodeSummary> items) {}

  public record SnippetLine(int line, String text) {}

  public record Snippet(
      String evidenceId,
      String path,
      int startLine,
      int startCol,
      int endLine,
      int endCol,
      int contextLines,
      int maxLines,
      int fromLine,
      int toLine,
      boolean truncated,
      List<SnippetLine> lines) {}

  public record Findings(int total, List<ModelFinding> items) {}
}
