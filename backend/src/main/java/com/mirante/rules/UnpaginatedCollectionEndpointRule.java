package com.mirante.rules;

import com.mirante.correlation.FactsArtifact;
import com.mirante.model.ModelEdge;
import com.mirante.model.ModelFinding;
import com.mirante.model.ModelFlow;
import com.mirante.model.ModelFlowStep;
import com.mirante.model.ModelNode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** PERF-004: endpoint que retorna coleção e fluxo com leitura de tabela sem paginação/limite. */
final class UnpaginatedCollectionEndpointRule implements Rule {

  static final RuleMetadata METADATA =
      new RuleMetadata("PERF-004", "unpaginated-collection-endpoint", "1", "risk_pattern");

  private static final Set<String> LIMIT_KINDS =
      Set.of("pageable", "page", "slice", "limit", "first", "top");

  @Override
  public RuleMetadata metadata() {
    return METADATA;
  }

  @Override
  public RuleOutcome evaluate(RuleContext context) {
    if (!context.hasRuleFacts()) return new RuleOutcome(List.of());
    List<ModelFinding> findings = new ArrayList<>();
    for (Map.Entry<String, ModelNode> entry : context.nodes().entrySet()) {
      ModelNode endpoint = entry.getValue();
      if (!"endpoint".equals(endpoint.kind())) continue;
      List<ModelEdge> handledBy = context.outgoing(endpoint.key(), "handled_by");
      if (handledBy.isEmpty()) continue;
      String handlerKey = handledBy.get(0).toKey();
      if (!returnsCollection(context, handlerKey)) continue;

      List<ModelFlow> flows =
          context.flows().stream()
              .filter(flow -> "backend".equals(flow.scope()) && endpoint.key().equals(flow.entryNodeKey()))
              .toList();
      Set<String> flowKeys = new TreeSet<>();
      Set<String> readEdgeKeys = new TreeSet<>();
      for (ModelFlow flow : flows) {
        flowKeys.add(flow.key());
        for (ModelFlowStep step : flow.steps()) {
          if (step.viaEdgeKey() == null) continue;
          context.edge(step.viaEdgeKey())
              .filter(edge -> "reads".equals(edge.kind()))
              .ifPresent(edge -> readEdgeKeys.add(edge.key()));
        }
      }
      if (flows.isEmpty()) {
        readEdgeKeys.addAll(reachableReadEdges(context, endpoint.key()));
      }
      if (readEdgeKeys.isEmpty()) continue;

      List<ModelEdge> unpaginated = new ArrayList<>();
      for (String edgeKey : readEdgeKeys) {
        ModelEdge edge = context.edge(edgeKey).orElse(null);
        if (edge == null) continue;
        if (!hasLimit(context, edge.fromKey())) unpaginated.add(edge);
      }
      if (unpaginated.isEmpty()) continue;
      unpaginated.sort(Comparator.comparing(ModelEdge::key));

      List<String> evidenceIds = new ArrayList<>();
      evidenceIds.addAll(endpoint.evidenceIds());
      context.node(handlerKey).ifPresent(node -> evidenceIds.addAll(node.evidenceIds()));
      for (ModelEdge edge : unpaginated) {
        evidenceIds.addAll(edge.evidenceIds());
        addQueryEvidence(context, edge.fromKey(), evidenceIds);
      }
      List<String> evidence = RuleSupport.sortedUnique(evidenceIds);
      if (evidence.isEmpty()) continue;

      List<String> nodeKeys = new ArrayList<>();
      nodeKeys.add(endpoint.key());
      nodeKeys.add(handlerKey);
      Set<String> tables = new TreeSet<>();
      Set<String> readFunctions = new TreeSet<>();
      List<Object> readsInputs = new ArrayList<>();
      for (ModelEdge edge : unpaginated) {
        tables.add(edge.toKey());
        readFunctions.add(edge.fromKey());
        readsInputs.add(
            RuleSupport.map(
                "edgeKey", edge.key(),
                "fromKey", edge.fromKey(),
                "tableKey", edge.toKey()));
      }
      nodeKeys.addAll(readFunctions);
      nodeKeys.addAll(tables);
      List<String> edgeKeys = new ArrayList<>();
      for (ModelEdge edge : handledBy) edgeKeys.add(edge.key());
      for (ModelEdge edge : unpaginated) edgeKeys.add(edge.key());

      Map<String, Object> inputs =
          RuleSupport.map(
              "endpointKey", endpoint.key(),
              "handlerKey", handlerKey,
              "flowKeys", List.copyOf(flowKeys),
              "reads", List.copyOf(readsInputs));
      String method = context.metadataString(endpoint, "httpMethod");
      String path = context.metadataString(endpoint, "path");
      String endpointLabel = (method.isBlank() ? "" : method + " ") + (path.isBlank() ? endpoint.name() : path);
      findings.add(
          RuleSupport.finding(
              METADATA,
              "high",
              endpoint.key(),
              "Endpoint de coleção sem paginação ou limite",
              "O endpoint " + endpointLabel.trim()
                  + " retorna uma coleção e lê " + RuleSupport.names(new ArrayList<>(tables))
                  + " sem paginação ou limite demonstrável no fluxo analisado.",
              new ModelFinding.Anchors(nodeKeys, edgeKeys, List.copyOf(flowKeys)),
              evidence,
              List.of(
                  "O endpoint expõe uma coleção sem parâmetro de paginação/limite e o fluxo analisado alcança a leitura de tabela indicada sem aplicar limite."),
              List.of(
                  "Verifique o volume esperado da tabela e meça tempo, memória e tamanho da resposta do endpoint; teste com um volume representativo e confirme se não há limite imposto fora do fluxo analisado."),
              new ModelFinding.Recommendation(
                  "Adicionar paginação por cursor ou offset com limite máximo e ordenação estável, ou impor um limite explícito na consulta.",
                  "Controlar o volume de dados lido, serializado e transferido por requisição, evitando respostas e uso de memória proporcionais ao tamanho da tabela.",
                  List.of(
                      "Mudar o contrato do endpoint pode impactar clientes existentes; versionar ou manter compatibilidade.",
                      "Paginação por offset fica lenta em grandes deslocamentos; cursor/keyset pode ser preferível conforme a consulta.")),
              List.of(
                  "Se a tabela tiver tamanho comprovadamente limitado ou se houver limite/paginação garantido fora das evidências analisadas, o risco pode não se materializar."),
              inputs));
    }
    return new RuleOutcome(findings);
  }

  private static boolean returnsCollection(RuleContext context, String functionKey) {
    for (RuleContext.RuleSource source : context.ruleSources()) {
      for (FactsArtifact.FunctionRule function : source.ruleFacts().functions()) {
        if (function.functionKey().equals(functionKey)) {
          return Boolean.TRUE.equals(function.returnsCollection());
        }
      }
    }
    return false;
  }

  private static boolean hasLimit(RuleContext context, String functionKey) {
    for (RuleContext.RuleSource source : context.ruleSources()) {
      for (FactsArtifact.RepositoryQueryRule query : source.ruleFacts().repositoryQueries()) {
        if (!query.functionKey().equals(functionKey)) continue;
        for (String kind : query.paginationKinds()) {
          if (LIMIT_KINDS.contains(kind)) return true;
        }
      }
    }
    return false;
  }

  private static void addQueryEvidence(
      RuleContext context, String functionKey, List<String> evidenceIds) {
    for (RuleContext.RuleSource source : context.ruleSources()) {
      for (FactsArtifact.RepositoryQueryRule query : source.ruleFacts().repositoryQueries()) {
        if (!query.functionKey().equals(functionKey)) continue;
        context.evidenceId(source.facts(), query.evidence()).ifPresent(evidenceIds::add);
      }
    }
  }

  private static Set<String> reachableReadEdges(RuleContext context, String endpointKey) {
    Set<String> readEdges = new TreeSet<>();
    Set<String> visited = new HashSet<>();
    ArrayDeque<String> queue = new ArrayDeque<>();
    Map<String, Integer> depth = new HashMap<>();
    queue.add(endpointKey);
    visited.add(endpointKey);
    depth.put(endpointKey, 0);
    while (!queue.isEmpty()) {
      String nodeKey = queue.removeFirst();
      int currentDepth = depth.getOrDefault(nodeKey, 0);
      if (currentDepth >= 24) continue;
      for (ModelEdge edge : context.outgoing(nodeKey)) {
        if (!List.of("handled_by", "calls", "calls_external", "reads", "writes").contains(edge.kind())) {
          continue;
        }
        if ("reads".equals(edge.kind())) readEdges.add(edge.key());
        if (visited.add(edge.toKey())) {
          depth.put(edge.toKey(), currentDepth + 1);
          queue.addLast(edge.toKey());
        }
      }
    }
    return readEdges;
  }
}
