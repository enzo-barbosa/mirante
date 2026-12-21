package com.mirante.rules;

import com.mirante.correlation.FactsArtifact;
import com.mirante.model.ModelEdge;
import com.mirante.model.ModelFinding;
import com.mirante.model.ModelNode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** PERF-005: caminho de método @Transactional até chamada externa sem fronteira assíncrona. */
final class ExternalCallInsideTransactionRule implements Rule {

  static final RuleMetadata METADATA =
      new RuleMetadata("PERF-005", "external-call-inside-transaction", "1", "risk_pattern");

  @Override
  public RuleMetadata metadata() {
    return METADATA;
  }

  @Override
  public RuleOutcome evaluate(RuleContext context) {
    if (!context.hasRuleFacts()) return new RuleOutcome(List.of());
    List<ModelFinding> findings = new ArrayList<>();
    for (RuleContext.RuleSource source : context.ruleSources()) {
      FactsArtifact facts = source.facts();
      FactsArtifact.RuleFacts ruleFacts = source.ruleFacts();
      Map<String, FactsArtifact.FunctionRule> functions = new HashMap<>();
      for (FactsArtifact.FunctionRule function : ruleFacts.functions()) {
        functions.put(function.functionKey(), function);
      }
      Map<String, Group> groups = new TreeMap<>();
      for (FactsArtifact.FunctionRule start : ruleFacts.functions()) {
        if (!Boolean.TRUE.equals(start.transactional())) continue;
        Set<String> visited = new HashSet<>();
        List<String> pathNodes = new ArrayList<>();
        List<String> pathEdges = new ArrayList<>();
        pathNodes.add(start.functionKey());
        traverse(
            context,
            facts,
            functions,
            ruleFacts,
            start.functionKey(),
            pathNodes,
            pathEdges,
            visited,
            groups);
      }
      for (Group group : groups.values()) {
        ModelNode startNode = context.node(group.startKey).orElse(null);
        ModelNode externalNode = context.node(group.externalKey).orElse(null);
        String startName = startNode == null ? group.startKey : startNode.name();
        String externalName = externalNode == null ? group.externalKey : externalNode.name();
        List<String> evidence = RuleSupport.sortedUnique(group.evidenceIds);
        if (evidence.isEmpty()) continue;
        Map<String, Object> inputs =
            RuleSupport.map(
                "entryFunctionKey", group.startKey,
                "externalTargetKey", group.externalKey,
                "pathEdges", RuleSupport.sortedUnique(group.edgeKeys));
        findings.add(
            RuleSupport.finding(
                METADATA,
                group.confidence,
                group.startKey + "\n" + group.externalKey,
                "Chamada externa dentro de transação",
                "A função transacional " + startName + " alcança a chamada externa " + externalName
                    + " sem fronteira assíncrona; a transação pode permanecer aberta durante a espera de rede.",
                new ModelFinding.Anchors(List.copyOf(group.nodeKeys), List.copyOf(group.edgeKeys), List.of()),
                evidence,
                List.of(
                    "A função de entrada está anotada com @Transactional e é invocada através do proxy do Spring; a chamada externa é síncrona e ocorre dentro da mesma transação."),
                List.of(
                    "Meça o tempo da transação e das chamadas externas; verifique se conexões/locks do banco ficam retidos durante a espera e teste com latência ou timeout do serviço externo."),
                new ModelFinding.Recommendation(
                    "Mover a chamada externa para fora da transação (antes de abrir a transação ou após o commit) ou usar um mecanismo assíncrono/outbox com idempotência.",
                    "Encurtar a duração da transação e reduzir o tempo em que conexões e locks ficam retidos por latência de rede.",
                    List.of(
                        "Retirar a chamada da transação pode exigir compensação ou idempotência se o serviço externo falhar depois da gravação local.",
                        "Processamento assíncrono muda a consistência visível e exige monitoramento de falhas/retentativas.")),
                List.of(
                    "Se a função não estiver sendo chamada via proxy (auto-invocação) ou se a chamada externa estiver fora da transação por configuração/fronteira assíncrona, o padrão pode não ocorrer."),
                inputs));
      }
    }
    return new RuleOutcome(findings);
  }

  private static void traverse(
      RuleContext context,
      FactsArtifact facts,
      Map<String, FactsArtifact.FunctionRule> functions,
      FactsArtifact.RuleFacts ruleFacts,
      String startKey,
      List<String> pathNodes,
      List<String> pathEdges,
      Set<String> visited,
      Map<String, Group> groups) {
    String current = pathNodes.get(pathNodes.size() - 1);
    if (pathEdges.size() >= 24) return;
    visited.add(current);
    for (ModelEdge edge : context.outgoing(current)) {
      if ("calls".equals(edge.kind())) {
        String next = edge.toKey();
        FactsArtifact.FunctionRule targetFunction = functions.get(next);
        ModelNode targetNode = context.node(next).orElse(null);
        boolean asyncTarget =
            (targetFunction != null && Boolean.TRUE.equals(targetFunction.async()))
                || (targetNode != null && targetNode.metadata() != null
                    && Boolean.TRUE.equals(targetNode.metadata().get("async")));
        boolean asyncEdge = edge.attributes() != null && "async".equals(edge.attributes().get("mode"));
        if (asyncTarget || asyncEdge || visited.contains(next)) continue;
        pathNodes.add(next);
        pathEdges.add(edge.key());
        traverse(context, facts, functions, ruleFacts, startKey, pathNodes, pathEdges, visited, groups);
        pathEdges.remove(pathEdges.size() - 1);
        pathNodes.remove(pathNodes.size() - 1);
      } else if ("calls_external".equals(edge.kind())) {
        ModelNode targetNode = context.node(edge.toKey()).orElse(null);
        boolean resolvedTarget = targetNode != null && "external_service".equals(targetNode.kind());
        String confidence =
            !resolvedTarget
                ? "low"
                : pathIsHighConfidence(context, startKey, edge, pathEdges)
                    ? "high"
                    : "medium";
        String groupKey = startKey + "\n" + edge.toKey();
        Group group =
            groups.computeIfAbsent(groupKey, ignored -> new Group(startKey, edge.toKey()));
        group.acceptConfidence(confidence);
        group.nodeKeys.addAll(pathNodes);
        group.nodeKeys.add(edge.toKey());
        group.edgeKeys.addAll(pathEdges);
        group.edgeKeys.add(edge.key());
        group.evidenceIds.addAll(edge.evidenceIds());
        for (String nodeKey : pathNodes) {
          context.node(nodeKey).ifPresent(node -> group.evidenceIds.addAll(node.evidenceIds()));
        }
        if (resolvedTarget) {
          for (String edgeKey : pathEdges) {
            context.edge(edgeKey).ifPresent(pathEdge -> group.evidenceIds.addAll(pathEdge.evidenceIds()));
          }
          context.node(edge.toKey()).ifPresent(node -> group.evidenceIds.addAll(node.evidenceIds()));
        }
        addCallSiteEvidence(context, facts, ruleFacts, current, edge.toKey(), group.evidenceIds);
      }
    }
    visited.remove(current);
  }

  private static boolean pathIsHighConfidence(
      RuleContext context, String startKey, ModelEdge externalEdge, List<String> pathEdges) {
    if (externalEdge.derivation() != null && !"inferred".equals(externalEdge.derivation())
        && !"direct".equals(externalEdge.derivation())) {
      return false;
    }
    if ("direct".equals(externalEdge.derivation())) return false;
    for (String edgeKey : pathEdges) {
      ModelEdge edge = context.edge(edgeKey).orElse(null);
      if (edge == null || !"resolved".equals(edge.derivation())) return false;
      if ("low".equals(edge.confidence())) return false;
    }
    // auto-invocação (mesmo dono) deixa a confiança média
    ModelNode startNode = context.node(startKey).orElse(null);
    if (startNode != null && startNode.parentKey() != null) {
      for (ModelEdge incoming : context.incoming(startKey, "calls")) {
        if (startKey.equals(incoming.fromKey())) continue;
        ModelNode caller = context.node(incoming.fromKey()).orElse(null);
        if (caller != null && startNode.parentKey().equals(caller.parentKey())) return false;
      }
    }
    return true;
  }

  private static void addCallSiteEvidence(
      RuleContext context,
      FactsArtifact facts,
      FactsArtifact.RuleFacts ruleFacts,
      String callerKey,
      String targetKey,
      Set<String> out) {
    for (FactsArtifact.CallSiteRule site : ruleFacts.callSites()) {
      if (!"calls_external".equals(site.edgeKind())) continue;
      if (!callerKey.equals(site.callerKey()) || !targetKey.equals(site.targetKey())) continue;
      context.evidenceId(facts, site.evidence()).ifPresent(out::add);
    }
  }

  private static final class Group {
    private final String startKey;
    private final String externalKey;
    private String confidence = "low";
    private final Set<String> nodeKeys = new TreeSet<>();
    private final Set<String> edgeKeys = new TreeSet<>();
    private final Set<String> evidenceIds = new TreeSet<>();

    private Group(String startKey, String externalKey) {
      this.startKey = startKey;
      this.externalKey = externalKey;
    }

    private void acceptConfidence(String value) {
      if (rank(value) > rank(confidence)) confidence = value;
    }

    private static int rank(String value) {
      return switch (value == null ? "" : value) {
        case "high" -> 3;
        case "medium" -> 2;
        case "low" -> 1;
        default -> 0;
      };
    }
  }
}
