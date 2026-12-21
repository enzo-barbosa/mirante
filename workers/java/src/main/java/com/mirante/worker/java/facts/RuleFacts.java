package com.mirante.worker.java.facts;

import java.util.List;

/** Sinais estruturais source-only para as regras de desempenho (ADR-0015; facts v0). */
public record RuleFacts(
    List<FunctionFact> functions,
    List<LoopFact> loops,
    List<CallSiteFact> callSites,
    List<AssociationFact> associations,
    List<AssociationAccessFact> associationAccesses,
    List<RepositoryQueryFact> repositoryQueries,
    List<ConfigFact> config) {

  public RuleFacts {
    functions = functions == null ? List.of() : List.copyOf(functions);
    loops = loops == null ? List.of() : List.copyOf(loops);
    callSites = callSites == null ? List.of() : List.copyOf(callSites);
    associations = associations == null ? List.of() : List.copyOf(associations);
    associationAccesses =
        associationAccesses == null ? List.of() : List.copyOf(associationAccesses);
    repositoryQueries = repositoryQueries == null ? List.of() : List.copyOf(repositoryQueries);
    config = config == null ? List.of() : List.copyOf(config);
  }

  public static RuleFacts empty() {
    return new RuleFacts(
        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
  }

  public record FunctionFact(
      String functionKey,
      String returnType,
      boolean returnsCollection,
      boolean transactional,
      boolean readOnly,
      boolean async) {}

  public record LoopFact(
      String id, String functionKey, String kind, boolean iteratesCollection, Evidence evidence) {}

  public record CallSiteFact(
      String callerKey,
      String targetKey,
      String edgeKind,
      String derivation,
      String confidence,
      String heuristicId,
      String heuristicVersion,
      int order,
      boolean standalone,
      String blockId,
      int statementIndex,
      List<String> assignedSymbols,
      List<String> usedSymbols,
      List<String> loopIds,
      Evidence evidence) {}

  public record AssociationFact(
      String ownerTypeKey,
      String ownerType,
      String fieldName,
      String targetType,
      String relation,
      String fetch,
      boolean fetchExplicit,
      Evidence evidence) {}

  public record AssociationAccessFact(
      String functionKey,
      String ownerTypeKey,
      String associationName,
      String fetch,
      List<String> loopIds,
      Evidence evidence) {}

  public record RepositoryQueryFact(
      String functionKey,
      List<String> paginationKinds,
      boolean joinFetch,
      boolean entityGraph,
      Evidence evidence) {}

  public record ConfigFact(String key, String value, Evidence evidence) {}
}
