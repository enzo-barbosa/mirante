package com.mirante.api;

import com.mirante.api.ApiQueryRepository.ModuleTypeRow;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.platform.CurrentUserService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Regras de consulta, validação de parâmetros e montagem dos DTOs da API (F2d). */
@Service
public class ApiQueryService {

  private static final int DESTINATIONS_LIMIT = 200;
  private static final int AGGREGATED_EDGES_LIMIT = 500;

  private final ApiQueryRepository queries;
  private final EvidenceSnippetService snippets;
  private final ObjectMapper objectMapper;
  private final AnalysisRunRepository runs;
  private final CurrentUserService currentUser;

  public ApiQueryService(
      ApiQueryRepository queries,
      EvidenceSnippetService snippets,
      ObjectMapper objectMapper,
      AnalysisRunRepository runs,
      CurrentUserService currentUser) {
    this.queries = queries;
    this.snippets = snippets;
    this.objectMapper = objectMapper;
    this.runs = runs;
    this.currentUser = currentUser;
  }

  public ApiDtos.RunSummary run(UUID runId) {
    var run = requireReadableRun(runId);
    Map<String, Object> versions =
        run.versions == null ? Map.of() : new TreeMap<>(run.versions);
    Map<String, Object> summary = run.summary == null ? Map.of() : new TreeMap<>(run.summary);
    return new ApiDtos.RunSummary(
        run.id,
        run.status,
        run.stage,
        run.progress,
        versions,
        summary,
        new ApiDtos.CoverageView(queries.coverageMetrics(runId)));
  }

  public ApiDtos.RunStatusView runStatus(UUID runId) {
    UUID userId = currentUser.requireUserId();
    if (!queries.ownsRun(runId, userId)) throw runNotFound();
    var run = runs.findById(runId).orElseThrow(ApiQueryService::runNotFound);
    ApiDtos.RunErrorView error =
        run.errorCode == null
            ? null
            : new ApiDtos.RunErrorView(
                run.errorCode, run.errorMessage == null ? "" : run.errorMessage);
    return new ApiDtos.RunStatusView(
        run.id,
        run.status,
        run.stage,
        run.progress,
        error,
        run.createdAt,
        run.startedAt,
        run.finishedAt,
        run.updatedAt);
  }

  public ApiDtos.Overview overview(UUID runId) {
    requireReadableRun(runId);
    Map<String, ApiDtos.ModuleOverview> modules = new TreeMap<>();
    for (var header : queries.modules(runId)) {
      modules.put(
          header.key(),
          new ApiDtos.ModuleOverview(
              header.key(),
              header.name(),
              header.qualifiedName(),
              null,
              new TreeMap<>(),
              new TreeMap<>()));
    }
    Map<String, Map<String, Integer>> moduleKinds = new TreeMap<>();
    Map<String, Map<String, Integer>> moduleLayers = new TreeMap<>();
    for (String key : modules.keySet()) {
      moduleKinds.put(key, new TreeMap<>());
      moduleLayers.put(key, new TreeMap<>());
    }
    Map<String, Integer> globalKinds = new TreeMap<>();
    Map<String, Integer> globalLayers = new TreeMap<>();
    for (var aggregate : queries.nodeAggregates(runId)) {
      globalKinds.merge(aggregate.kind(), aggregate.count(), Integer::sum);
      String layer = aggregate.layer() == null ? "unknown" : aggregate.layer();
      globalLayers.merge(layer, aggregate.count(), Integer::sum);
      if (aggregate.moduleKey() != null && modules.containsKey(aggregate.moduleKey())) {
        moduleKinds.get(aggregate.moduleKey()).merge(aggregate.kind(), aggregate.count(), Integer::sum);
        moduleLayers
            .get(aggregate.moduleKey())
            .merge(layer, aggregate.count(), Integer::sum);
      }
    }
    List<ApiDtos.ModuleOverview> moduleItems =
        modules.values().stream()
            .map(
                module ->
                    new ApiDtos.ModuleOverview(
                        module.key(),
                        module.name(),
                        module.qualifiedName(),
                        totals(moduleKinds.get(module.key())),
                        moduleKinds.get(module.key()),
                        moduleLayers.get(module.key())))
            .toList();
    List<ApiDtos.NodeSummary> fetchedDestinations =
        queries.destinations(runId, DESTINATIONS_LIMIT + 1);
    boolean destinationsTruncated = fetchedDestinations.size() > DESTINATIONS_LIMIT;
    List<ApiDtos.NodeSummary> destinations =
        destinationsTruncated
            ? List.copyOf(fetchedDestinations.subList(0, DESTINATIONS_LIMIT))
            : List.copyOf(fetchedDestinations);
    List<ApiDtos.AggregatedEdge> fetchedEdges =
        queries.aggregatedEdges(runId, AGGREGATED_EDGES_LIMIT + 1);
    boolean aggregatedEdgesTruncated = fetchedEdges.size() > AGGREGATED_EDGES_LIMIT;
    List<ApiDtos.AggregatedEdge> aggregatedEdges =
        aggregatedEdgesTruncated
            ? List.copyOf(fetchedEdges.subList(0, AGGREGATED_EDGES_LIMIT))
            : List.copyOf(fetchedEdges);
    return new ApiDtos.Overview(
        moduleItems,
        totals(globalKinds),
        globalKinds,
        globalLayers,
        destinations,
        destinationsTruncated,
        aggregatedEdges,
        aggregatedEdgesTruncated);
  }

  public ApiDtos.ModuleMap moduleMap(UUID runId, String key, String expand, int limit) {
    requireReadableRun(runId);
    String validatedKey = requiredParameter(key, "key", 512);
    String validatedExpand = optionalParameter(expand, "expand", 512);
    int validatedLimit = range(limit, 1, 200, "limit");
    ApiDtos.NodeSummary module =
        queries
            .moduleSummary(runId, validatedKey)
            .orElseThrow(ApiQueryService::moduleNotFound);
    List<ApiDtos.ModuleTypeGroup> groups =
        moduleGroups(queries.moduleTypes(runId, validatedKey, validatedLimit));
    List<ApiDtos.NodeSummary> fetchedSurrounding =
        queries.moduleSurrounding(runId, validatedKey, validatedLimit + 1);
    boolean surroundingTruncated = fetchedSurrounding.size() > validatedLimit;
    List<ApiDtos.NodeSummary> surrounding =
        surroundingTruncated
            ? List.copyOf(fetchedSurrounding.subList(0, validatedLimit))
            : List.copyOf(fetchedSurrounding);
    ApiDtos.ExpandedFunctions expandedFunctions = null;
    Long expandId = null;
    if (validatedExpand != null) {
      var expandable =
          queries
              .expandableType(runId, validatedKey, validatedExpand)
              .orElseThrow(ApiQueryService::nodeNotFound);
      expandId = expandable.id();
      List<ApiDtos.NodeSummary> fetchedFunctions =
          queries.childFunctions(runId, expandId, validatedLimit + 1);
      boolean functionsTruncated = fetchedFunctions.size() > validatedLimit;
      List<ApiDtos.NodeSummary> functions =
          functionsTruncated
              ? List.copyOf(fetchedFunctions.subList(0, validatedLimit))
              : List.copyOf(fetchedFunctions);
      expandedFunctions =
          new ApiDtos.ExpandedFunctions(
              validatedExpand,
              queries.childFunctionCount(runId, expandId),
              functionsTruncated,
              functions);
    }
    List<ApiDtos.EdgeSummary> fetchedEdges =
        queries.moduleEdges(runId, validatedKey, expandId, validatedLimit + 1);
    boolean edgesTruncated = fetchedEdges.size() > validatedLimit;
    List<ApiDtos.EdgeSummary> edges =
        edgesTruncated
            ? List.copyOf(fetchedEdges.subList(0, validatedLimit))
            : List.copyOf(fetchedEdges);
    return new ApiDtos.ModuleMap(
        module,
        groups,
        surrounding,
        surroundingTruncated,
        expandedFunctions,
        edges,
        edgesTruncated);
  }

  private static List<ApiDtos.ModuleTypeGroup> moduleGroups(List<ModuleTypeRow> rows) {
    Map<GroupKey, List<ApiDtos.NodeSummary>> nodes = new LinkedHashMap<>();
    Map<GroupKey, Integer> totals = new LinkedHashMap<>();
    for (ModuleTypeRow row : rows) {
      GroupKey group = new GroupKey(row.layer(), row.stereotype());
      nodes.computeIfAbsent(group, ignored -> new ArrayList<>()).add(row.node());
      totals.put(group, row.total());
    }
    return nodes.entrySet().stream()
        .map(
            entry -> {
              GroupKey group = entry.getKey();
              int total = totals.get(group);
              return new ApiDtos.ModuleTypeGroup(
                  group.layer(),
                  group.stereotype(),
                  total,
                  total > entry.getValue().size(),
                  List.copyOf(entry.getValue()));
            })
        .toList();
  }

  private record GroupKey(String layer, String stereotype) {}

  public ApiDtos.NodeDetail node(UUID runId, String key) {
    requireReadableRun(runId);
    String validatedKey = requiredParameter(key, "key", 512);
    var row =
        queries
            .node(runId, validatedKey)
            .orElseThrow(ApiQueryService::nodeNotFound);
    JsonNode metadata = parseJson(row.metadataJson());
    return new ApiDtos.NodeDetail(
        row.key(),
        row.kind(),
        row.name(),
        row.qualifiedName(),
        row.language(),
        row.moduleKey(),
        row.parentKey(),
        row.layer(),
        row.derivation(),
        row.confidence(),
        metadata,
        queries.nodeEvidence(runId, validatedKey));
  }

  public ApiDtos.Neighbors neighbors(
      UUID runId, String key, String direction, String kind, int limit) {
    requireReadableRun(runId);
    String validatedKey = requiredParameter(key, "key", 512);
    String validatedDirection = validateDirection(direction);
    String validatedKind = validateKind(kind);
    int validatedLimit = range(limit, 1, 200, "limit");
    long nodeId =
        queries
            .nodeId(runId, validatedKey)
            .orElseThrow(ApiQueryService::nodeNotFound);
    List<ApiDtos.NeighborItem> fetched =
        queries.neighbors(
            runId, nodeId, validatedDirection, validatedKind, validatedLimit + 1);
    boolean truncated = fetched.size() > validatedLimit;
    List<ApiDtos.NeighborItem> items =
        truncated ? List.copyOf(fetched.subList(0, validatedLimit)) : List.copyOf(fetched);
    return new ApiDtos.Neighbors(
        validatedKey, validatedDirection, validatedKind, validatedLimit, truncated, items);
  }

  public ApiDtos.Flows flows(UUID runId) {
    requireReadableRun(runId);
    List<ApiDtos.FlowSummary> items = queries.flows(runId);
    return new ApiDtos.Flows(items.size(), items);
  }

  public ApiDtos.FlowDetail flowDetail(UUID runId, String key) {
    requireReadableRun(runId);
    String validatedKey = requiredParameter(key, "key", 512);
    return queries
        .flowDetail(runId, validatedKey)
        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "FLOW_NOT_FOUND", "Fluxo não encontrado"));
  }

  public ApiDtos.SearchResult search(UUID runId, String q, int limit) {
    requireReadableRun(runId);
    String term = validateSearchTerm(q);
    int validatedLimit = range(limit, 1, 100, "limit");
    List<ApiDtos.NodeSummary> fetched = queries.search(runId, term, validatedLimit + 1);
    boolean truncated = fetched.size() > validatedLimit;
    List<ApiDtos.NodeSummary> items =
        truncated ? List.copyOf(fetched.subList(0, validatedLimit)) : List.copyOf(fetched);
    return new ApiDtos.SearchResult(term, validatedLimit, truncated, items);
  }

  public ApiDtos.Snippet snippet(
      UUID runId, String evidenceId, int contextLines, int maxLines) {
    requireReadableRun(runId);
    if (evidenceId == null || evidenceId.isBlank()) {
      throw invalid("evidenceId");
    }
    int validatedContext = range(contextLines, 0, 20, "contextLines");
    int validatedMaxLines = range(maxLines, 1, 200, "maxLines");
    return snippets.snippet(runId, evidenceId, validatedContext, validatedMaxLines);
  }

  public ApiDtos.Findings findings(UUID runId) {
    requireReadableRun(runId);
    List<com.mirante.model.ModelFinding> items = queries.findings(runId);
    return new ApiDtos.Findings(items.size(), items);
  }

  private AnalysisRun requireReadableRun(UUID runId) {
    UUID userId = currentUser.requireUserId();
    if (!queries.ownsRun(runId, userId)) throw runNotFound();
    var run =
        runs.findById(runId).orElseThrow(ApiQueryService::runNotFound);
    if (!"succeeded".equals(run.status)) {
      throw new ApiException(
          HttpStatus.CONFLICT, "RUN_NOT_SUCCEEDED", "Run ainda não foi publicado");
    }
    return run;
  }

  private static ApiException runNotFound() {
    return new ApiException(HttpStatus.NOT_FOUND, "RUN_NOT_FOUND", "Run não encontrado");
  }

  private static ApiException moduleNotFound() {
    return new ApiException(HttpStatus.NOT_FOUND, "MODULE_NOT_FOUND", "Módulo não encontrado");
  }

  private static ApiException nodeNotFound() {
    return new ApiException(HttpStatus.NOT_FOUND, "NODE_NOT_FOUND", "Nó não encontrado");
  }

  private JsonNode parseJson(String value) {
    try {
      return objectMapper.readTree(value == null || value.isBlank() ? "{}" : value);
    } catch (Exception e) {
      throw new IllegalStateException("metadados persistidos inválidos");
    }
  }

  private static ApiDtos.Totals totals(Map<String, Integer> byKind) {
    int nodes = byKind.values().stream().mapToInt(Integer::intValue).sum();
    return new ApiDtos.Totals(
        nodes,
        byKind.getOrDefault("type", 0),
        byKind.getOrDefault("function", 0),
        byKind.getOrDefault("endpoint", 0),
        byKind.getOrDefault("table", 0),
        byKind.getOrDefault("external_service", 0),
        byKind.getOrDefault("unresolved", 0));
  }

  private static String validateDirection(String direction) {
    if (direction == null || direction.isBlank()) throw invalid("direction");
    return switch (direction) {
      case "both", "out", "in" -> direction;
      default -> throw invalid("direction");
    };
  }

  private static String validateKind(String kind) {
    if (kind == null) return null;
    if (kind.isBlank() || kind.length() > 64) throw invalid("kind");
    return kind;
  }

  private static String validateSearchTerm(String q) {
    if (q == null) throw invalid("q");
    String term = q.trim();
    if (term.length() < 2 || term.length() > 100) throw invalid("q");
    return term;
  }

  private static String requiredParameter(String value, String name, int maxLength) {
    if (value == null || value.isBlank() || value.length() > maxLength) throw invalid(name);
    return value;
  }

  private static String optionalParameter(String value, String name, int maxLength) {
    if (value == null) return null;
    if (value.isBlank() || value.length() > maxLength) throw invalid(name);
    return value;
  }

  private static int range(int value, int min, int max, String name) {
    if (value < min || value > max) throw invalid(name);
    return value;
  }

  private static ApiException invalid(String name) {
    return new ApiException(
        HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parâmetro inválido: " + name);
  }
}
