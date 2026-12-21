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

/** PERF-002: acesso a associação JPA LAZY (default ou explícita) dentro de laço sobre entidades. */
final class LazyAssociationInLoopRule implements Rule {

  static final RuleMetadata METADATA =
      new RuleMetadata("PERF-002", "lazy-association-in-loop", "1", "risk_pattern");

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
      Map<String, FactsArtifact.LoopRule> loops = new HashMap<>();
      for (FactsArtifact.LoopRule loop : ruleFacts.loops()) loops.put(loop.id(), loop);
      Map<String, FactsArtifact.AssociationRule> associations = new HashMap<>();
      for (FactsArtifact.AssociationRule association : ruleFacts.associations()) {
        associations.put(association.ownerTypeKey() + "\n" + association.fieldName(), association);
      }
      Set<String> mitigatedTables = mitigatedTables(context, ruleFacts);
      boolean unmappedMitigation = !mitigatedTables.isEmpty() && mitigatedTables.contains("*");
      Map<String, Group> groups = new TreeMap<>();
      for (FactsArtifact.AssociationAccessRule access : ruleFacts.associationAccesses()) {
        if (!"LAZY".equals(access.fetch())) continue;
        List<FactsArtifact.LoopRule> iteratingLoops =
            access.loopIds().stream()
                .map(loops::get)
                .filter(loop -> loop != null && Boolean.TRUE.equals(loop.iteratesCollection()))
                .toList();
        if (iteratingLoops.isEmpty()) continue;
        if (isMitigated(context, access.ownerTypeKey(), mitigatedTables, unmappedMitigation)) {
          continue;
        }
        FactsArtifact.AssociationRule association =
            associations.get(access.ownerTypeKey() + "\n" + access.associationName());
        if (association == null || !"LAZY".equals(association.fetch())) continue;
        List<String> evidenceIds = new ArrayList<>();
        context.evidenceId(facts, access.evidence()).ifPresent(evidenceIds::add);
        context.evidenceId(facts, association.evidence()).ifPresent(evidenceIds::add);
        for (FactsArtifact.LoopRule loop : iteratingLoops) {
          context.evidenceId(facts, loop.evidence()).ifPresent(evidenceIds::add);
        }
        if (evidenceIds.isEmpty()) continue;
        String groupKey =
            access.functionKey()
                + "\n"
                + access.ownerTypeKey()
                + "\n"
                + access.associationName();
        Group group =
            groups.computeIfAbsent(
                groupKey,
                ignored ->
                    new Group(
                        access.functionKey(), access.ownerTypeKey(), access.associationName()));
        group.loopIds.addAll(access.loopIds());
        group.evidenceIds.addAll(evidenceIds);
      }
      for (Group group : groups.values()) {
        ModelNode function = context.node(group.functionKey).orElse(null);
        ModelNode owner = context.node(group.ownerTypeKey).orElse(null);
        String functionName = function == null ? group.functionKey : function.name();
        String ownerName = owner == null ? group.ownerTypeKey : owner.name();
        List<String> evidence = RuleSupport.sortedUnique(group.evidenceIds);
        if (evidence.isEmpty()) continue;
        Map<String, Object> inputs =
            RuleSupport.map(
                "functionKey", group.functionKey,
                "ownerTypeKey", group.ownerTypeKey,
                "associationName", group.associationName,
                "fetch", "LAZY",
                "loopIds", RuleSupport.sortedUnique(group.loopIds));
        findings.add(
            RuleSupport.finding(
                METADATA,
                "medium",
                group.functionKey + "\n" + group.ownerTypeKey + "\n" + group.associationName,
                "Acesso a associação LAZY dentro de laço",
                "A função " + functionName + " acessa a associação LAZY " + group.associationName
                    + " de " + ownerName + " dentro de um laço; sem fetch antecipado, cada iteração pode disparar uma consulta adicional.",
                new ModelFinding.Anchors(
                    List.of(group.functionKey, group.ownerTypeKey), List.of(), List.of()),
                evidence,
                List.of(
                    "A associação é carregada sob demanda (LAZY) e o contexto de persistência permanece aberto durante o laço."),
                List.of(
                    "Conte as consultas SQL por requisição ao percorrer o laço e compare com uma carga única via join fetch ou @EntityGraph; verifique se o contexto já traz as associações carregadas."),
                new ModelFinding.Recommendation(
                    "Carregar a associação antecipadamente com join fetch, @EntityGraph ou batch fetch antes de percorrer o laço.",
                    "Evitar consultas adicionais por iteração e tornar o custo de carregamento previsível.",
                    List.of(
                        "O fetch antecipado pode ampliar o volume de dados carregados; avaliar paginação, projeção e associações realmente necessárias.",
                        "Alterar o fetch de uma associação compartilhada pode impactar outros fluxos que esperam carga tardia.")),
                List.of(
                    "Se a associação já estiver carregada no contexto de persistência ou se o provider aplicar batch fetch configurado, as consultas adicionais podem não ocorrer."),
                inputs));
      }
    }
    return new RuleOutcome(findings);
  }

  private static Set<String> mitigatedTables(
      RuleContext context, FactsArtifact.RuleFacts ruleFacts) {
    Set<String> tables = new HashSet<>();
    boolean anyFetchMitigation = false;
    for (FactsArtifact.RepositoryQueryRule query : ruleFacts.repositoryQueries()) {
      if (!Boolean.TRUE.equals(query.joinFetch()) && !Boolean.TRUE.equals(query.entityGraph())) {
        continue;
      }
      anyFetchMitigation = true;
      for (ModelEdge edge : context.outgoing(query.functionKey(), "reads")) {
        tables.add(edge.toKey());
      }
    }
    if (tables.isEmpty() && anyFetchMitigation) tables.add("*");
    return tables;
  }

  private static boolean isMitigated(
      RuleContext context, String ownerTypeKey, Set<String> mitigatedTables, boolean unmapped) {
    if (mitigatedTables.isEmpty()) return false;
    if (unmapped) return true;
    List<ModelEdge> ownerTables = context.outgoing(ownerTypeKey, "maps_to");
    if (ownerTables.isEmpty()) return true;
    for (ModelEdge mapsTo : ownerTables) {
      if (mitigatedTables.contains(mapsTo.toKey())) return true;
    }
    return false;
  }

  private static final class Group {
    private final String functionKey;
    private final String ownerTypeKey;
    private final String associationName;
    private final Set<String> loopIds = new TreeSet<>();
    private final Set<String> evidenceIds = new TreeSet<>();

    private Group(String functionKey, String ownerTypeKey, String associationName) {
      this.functionKey = functionKey;
      this.ownerTypeKey = ownerTypeKey;
      this.associationName = associationName;
    }
  }
}
