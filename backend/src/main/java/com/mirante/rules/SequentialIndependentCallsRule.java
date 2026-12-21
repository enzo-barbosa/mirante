package com.mirante.rules;

import com.mirante.correlation.FactsArtifact;
import com.mirante.model.ModelEdge;
import com.mirante.model.ModelFinding;
import com.mirante.model.ModelNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** PERF-003: chamadas consecutivas independentes a serviços externos/leituras de repositório fora de laço/transação. */
final class SequentialIndependentCallsRule implements Rule {

  static final RuleMetadata METADATA =
      new RuleMetadata("PERF-003", "sequential-independent-calls", "1", "opportunity");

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
      Map<String, List<FactsArtifact.CallSiteRule>> byCaller = new TreeMap<>();
      for (FactsArtifact.CallSiteRule site : ruleFacts.callSites()) {
        byCaller.computeIfAbsent(site.callerKey(), ignored -> new ArrayList<>()).add(site);
      }
      for (Map.Entry<String, List<FactsArtifact.CallSiteRule>> entry : byCaller.entrySet()) {
        String callerKey = entry.getKey();
        FactsArtifact.FunctionRule caller = functions.get(callerKey);
        if (caller == null || caller.transactional()) continue;
        List<FactsArtifact.CallSiteRule> sites = new ArrayList<>(entry.getValue());
        sites.sort(
            Comparator.comparingInt(FactsArtifact.CallSiteRule::order)
                .thenComparing(FactsArtifact.CallSiteRule::targetKey)
                .thenComparing(FactsArtifact.CallSiteRule::edgeKind));
        List<FactsArtifact.CallSiteRule> run = new ArrayList<>();
        Set<String> runAssigned = new HashSet<>();
        String currentBlock = null;
        for (FactsArtifact.CallSiteRule site : sites) {
          boolean eligible =
              site.standalone()
                  && site.loopIds().isEmpty()
                  && isEligibleTarget(context, site);
          boolean sameBlock = currentBlock == null || currentBlock.equals(site.blockId());
          boolean dependent = false;
          for (String used : site.usedSymbols()) {
            if (runAssigned.contains(used)) {
              dependent = true;
              break;
            }
          }
          if (!eligible || !sameBlock || dependent) {
            flush(context, facts, callerKey, run, findings);
            run.clear();
            runAssigned.clear();
            currentBlock = eligible ? site.blockId() : null;
            if (eligible) {
              run.add(site);
              runAssigned.addAll(site.assignedSymbols());
            }
            continue;
          }
          currentBlock = site.blockId();
          run.add(site);
          runAssigned.addAll(site.assignedSymbols());
        }
        flush(context, facts, callerKey, run, findings);
      }
    }
    return new RuleOutcome(findings);
  }

  private static boolean isEligibleTarget(RuleContext context, FactsArtifact.CallSiteRule site) {
    if ("calls_external".equals(site.edgeKind())) {
      return context.node(site.targetKey())
          .map(node -> "external_service".equals(node.kind()))
          .orElse(false);
    }
    if ("calls".equals(site.edgeKind())) {
      return context.isRepositoryFunction(site.targetKey())
          && context.hasTableRead(site.targetKey());
    }
    return false;
  }

  private static void flush(
      RuleContext context,
      FactsArtifact facts,
      String callerKey,
      List<FactsArtifact.CallSiteRule> run,
      List<ModelFinding> findings) {
    if (run.size() < 2) return;
    List<String> targetKeys = new ArrayList<>();
    List<String> edgeKeys = new ArrayList<>();
    List<String> evidenceIds = new ArrayList<>();
    List<Object> siteInputs = new ArrayList<>();
    FileNames names = new FileNames();
    for (FactsArtifact.CallSiteRule site : run) {
      targetKeys.add(site.targetKey());
      context.evidenceId(facts, site.evidence()).ifPresent(evidenceIds::add);
      List<ModelEdge> matching =
          context.edgesBetween(site.callerKey(), site.targetKey(), site.edgeKind());
      for (ModelEdge edge : matching) {
        edgeKeys.add(edge.key());
        if (edge.evidenceIds() != null) evidenceIds.addAll(edge.evidenceIds());
      }
      Names namesOf = new Names(context, site.targetKey());
      names.add(namesOf.targetName);
      siteInputs.add(
          RuleSupport.map(
              "edgeKind", site.edgeKind(),
              "order", site.order(),
              "statementIndex", site.statementIndex(),
              "targetKey", site.targetKey()));
    }
    List<String> evidence = RuleSupport.sortedUnique(evidenceIds);
    if (evidence.isEmpty()) return;
    ModelNode callerNode = context.node(callerKey).orElse(null);
    String callerName = callerNode == null ? callerKey : callerNode.name();
    List<String> nodeKeys = new ArrayList<>();
    nodeKeys.add(callerKey);
    nodeKeys.addAll(targetKeys);
    String logicalKey = callerKey + "\n" + String.join("\n", targetKeys);
    Map<String, Object> inputs =
        RuleSupport.map(
            "callerKey", callerKey,
            "blockId", run.get(0).blockId(),
            "sites", List.copyOf(siteInputs));
    findings.add(
        RuleSupport.finding(
            METADATA,
            "medium",
            logicalKey,
            "Chamadas independentes em sequência",
            "A função " + callerName + " executa " + run.size()
                + " chamadas independentes em sequência para " + RuleSupport.names(names.values)
                + "; elas podem ser combinadas ou executadas em paralelo.",
            new ModelFinding.Anchors(nodeKeys, edgeKeys, List.of()),
            evidence,
            List.of(
                "As chamadas são independentes entre si e idempotentes; nenhum resultado de uma chamada é usado pelas seguintes."),
            List.of(
                "Meça o tempo total e o número de chamadas por requisição; avalie executar em paralelo ou combinar as chamadas e compare sob carga."),
            new ModelFinding.Recommendation(
                "Combinar as chamadas em uma única operação quando houver API em lote ou executá-las em paralelo controlando timeout e concorrência.",
                "Reduzir a latência acumulada da sequência de idas e voltas de rede.",
                List.of(
                    "Paralelismo aumenta a concorrência sobre serviços externos e repositórios e pode atingir limites de taxa.",
                    "Mudar a ordem ou combinar chamadas pode alterar semântica de idempotência, tratamento de erro parcial ou consistência.")),
            List.of(
                "Se as chamadas dependerem de estado externo compartilhado, ordem de execução ou efeitos colaterais, a independência premissa não vale."),
            inputs));
  }

  private static final class Names {
    private final String targetName;

    private Names(RuleContext context, String targetKey) {
      ModelNode node = context.node(targetKey).orElse(null);
      this.targetName = node == null ? targetKey : node.name();
    }
  }

  private static final class FileNames {
    private final List<String> values = new ArrayList<>();

    private void add(String value) {
      if (!values.contains(value)) values.add(value);
    }
  }
}
