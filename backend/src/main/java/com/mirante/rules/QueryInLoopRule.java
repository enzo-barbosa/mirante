package com.mirante.rules;

import com.mirante.correlation.FactsArtifact;
import com.mirante.model.ModelEdge;
import com.mirante.model.ModelFinding;
import com.mirante.model.ModelNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** PERF-001: chamada resolvida a repositório/leitura de dados dentro de laço que itera coleção. */
final class QueryInLoopRule implements Rule {

  static final RuleMetadata METADATA =
      new RuleMetadata("PERF-001", "query-in-loop", "1", "risk_pattern");

  @Override
  public RuleMetadata metadata() {
    return METADATA;
  }

  @Override
  public RuleOutcome evaluate(RuleContext context) {
    if (!context.hasRuleFacts()) return new RuleOutcome(List.of());
    Map<String, Group> groups = new TreeMap<>();
    for (RuleContext.RuleSource source : context.ruleSources()) {
      FactsArtifact facts = source.facts();
      FactsArtifact.RuleFacts ruleFacts = source.ruleFacts();
      Map<String, FactsArtifact.LoopRule> loops = new TreeMap<>();
      for (FactsArtifact.LoopRule loop : ruleFacts.loops()) {
        loops.put(loop.id(), loop);
      }
      for (FactsArtifact.CallSiteRule site : ruleFacts.callSites()) {
        if (!"calls".equals(site.edgeKind()) || site.loopIds().isEmpty()) continue;
        List<FactsArtifact.LoopRule> iteratingLoops =
            site.loopIds().stream()
                .map(loops::get)
                .filter(loop -> loop != null && Boolean.TRUE.equals(loop.iteratesCollection()))
                .toList();
        if (iteratingLoops.isEmpty()) continue;
        if (!context.isRepositoryFunction(site.targetKey())) continue;
        String confidence = confidenceFor(site);
        List<String> evidenceIds = new ArrayList<>();
        context.evidenceId(facts, site.evidence()).ifPresent(evidenceIds::add);
        for (FactsArtifact.LoopRule loop : iteratingLoops) {
          context.evidenceId(facts, loop.evidence()).ifPresent(evidenceIds::add);
        }
        if (evidenceIds.isEmpty()) continue;
        String groupKey = site.callerKey() + "\n" + site.targetKey();
        Group group = groups.computeIfAbsent(groupKey, ignored -> new Group(site.callerKey(), site.targetKey()));
        group.acceptConfidence(confidence);
        group.loopIds.addAll(site.loopIds());
        group.evidenceIds.addAll(evidenceIds);
        group.derivations.add(site.derivation());
        if (site.heuristicId() != null) group.heuristics.add(site.heuristicId());
        for (ModelEdge edge : context.edgesBetween(site.callerKey(), site.targetKey(), "calls")) {
          group.edgeKeys.add(edge.key());
        }
      }
    }
    List<ModelFinding> findings = new ArrayList<>();
    for (Group group : groups.values()) {
      ModelNode caller = context.node(group.callerKey).orElse(null);
      ModelNode target = context.node(group.targetKey).orElse(null);
      String callerName = caller == null ? group.callerKey : caller.name();
      String targetName = target == null ? group.targetKey : target.name();
      List<String> evidence = RuleSupport.sortedUnique(group.evidenceIds);
      if (evidence.isEmpty()) continue;
      Map<String, Object> inputs = RuleSupport.map(
          "callerKey", group.callerKey,
          "targetKey", group.targetKey,
          "loopIds", RuleSupport.sortedUnique(group.loopIds),
          "derivations", RuleSupport.sortedUnique(group.derivations),
          "heuristics", RuleSupport.sortedUnique(group.heuristics));
      findings.add(
          RuleSupport.finding(
              METADATA,
              group.confidence,
              group.callerKey + "\n" + group.targetKey,
              "Consulta a repositório dentro de laço",
              "A função " + callerName + " chama " + targetName
                  + " dentro de um laço que itera uma coleção; cada iteração pode executar uma consulta ao banco.",
              new ModelFinding.Anchors(
                  List.of(group.callerKey, group.targetKey), List.copyOf(group.edgeKeys), List.of()),
              evidence,
              List.of(
                  "O laço executa uma iteração por elemento da coleção e a chamada ao repositório não é atendida por cache ou lote no trecho analisado."),
              List.of(
                  "Conte as consultas ao banco por requisição e compare o tempo do laço com e sem a consulta repetida; verifique se há cache ou batch fora do trecho."),
              new ModelFinding.Recommendation(
                  "Mover a consulta para fora do laço ou buscar os dados necessários em lote por uma única consulta com filtro/join.",
                  "Reduzir o número de idas ao banco proporcionais ao tamanho da coleção.",
                  List.of(
                      "Consultas em lote podem aumentar o volume de dados retornado e exigir filtros, projeção ou paginação adequados.",
                      "A consulta única pode alterar a ordenação ou a semântica de filtros aplicados por item.")),
              List.of(
                  "Se a coleção tiver tamanho limitado e a consulta estiver coberta por cache ou batch equivalente, o risco pode não se materializar."),
              inputs));
    }
    return new RuleOutcome(findings);
  }

  private static String confidenceFor(FactsArtifact.CallSiteRule site) {
    if ("resolved".equals(site.derivation())) return "high";
    if ("inferred".equals(site.derivation())) {
      if ("low".equals(site.confidence())) return "low";
      if ("high".equals(site.confidence()) && "spring-data-crud".equals(site.heuristicId())) {
        return "high";
      }
      return "medium";
    }
    return "low";
  }

  private static final class Group {
    private final String callerKey;
    private final String targetKey;
    private String confidence = "low";
    private final Set<String> loopIds = new TreeSet<>();
    private final Set<String> evidenceIds = new TreeSet<>();
    private final Set<String> edgeKeys = new TreeSet<>();
    private final Set<String> derivations = new TreeSet<>();
    private final Set<String> heuristics = new TreeSet<>();

    private Group(String callerKey, String targetKey) {
      this.callerKey = callerKey;
      this.targetKey = targetKey;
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
