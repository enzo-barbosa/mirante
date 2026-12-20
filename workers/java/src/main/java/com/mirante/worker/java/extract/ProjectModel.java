package com.mirante.worker.java.extract;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Registro em memória dos tipos, funções e vínculos do snapshot usados na resolução F2b. */
final class ProjectModel {

  record FunctionEntry(
      String key,
      String ownerFqn,
      String name,
      String signature,
      String paramTypes,
      List<String> parameterTypes,
      int arity,
      boolean varArgs,
      boolean constructor,
      boolean staticMethod,
      boolean async,
      boolean synthetic,
      String heuristicId,
      String heuristicVersion,
      Set<String> annotations) {}

  final TypeIndex index;
  private final Map<String, Set<String>> typeAnnotations = new TreeMap<>();
  private final Map<String, String> symbolKinds = new TreeMap<>();
  private final Map<String, String> stereotypes = new TreeMap<>();
  private final Map<String, FunctionEntry> functionsByKey = new TreeMap<>();
  private final Map<String, List<FunctionEntry>> methodsByOwnerName = new TreeMap<>();
  private final Map<String, List<FunctionEntry>> constructorsByOwner = new TreeMap<>();
  private final IdentityHashMap<com.github.javaparser.ast.Node, FunctionEntry> functionsByAst =
      new IdentityHashMap<>();
  private final Map<String, String> entityTables = new TreeMap<>();

  ProjectModel(TypeIndex index) {
    this.index = index;
  }

  void registerTypeMeta(
      String fqn, Set<String> annotations, String symbolKind, String stereotype) {
    typeAnnotations.put(fqn, Set.copyOf(annotations));
    symbolKinds.put(fqn, symbolKind);
    stereotypes.put(fqn, stereotype);
  }

  void registerFunction(FunctionEntry entry, com.github.javaparser.ast.Node astNode) {
    functionsByKey.put(entry.key(), entry);
    if (entry.constructor()) {
      constructorsByOwner.computeIfAbsent(entry.ownerFqn(), ignored -> new ArrayList<>()).add(entry);
    } else {
      methodsByOwnerName
          .computeIfAbsent(entry.ownerFqn() + "#" + entry.name(), ignored -> new ArrayList<>())
          .add(entry);
    }
    if (astNode != null) functionsByAst.put(astNode, entry);
  }

  void registerSynthetic(FunctionEntry entry) {
    registerFunction(entry, null);
  }

  void registerEntityTable(String entityFqn, String tableKey) {
    entityTables.put(entityFqn, tableKey);
  }

  String entityTable(String entityFqn) {
    return entityTables.get(entityFqn);
  }

  Set<String> annotationsOf(String fqn) {
    return typeAnnotations.getOrDefault(fqn, Set.of());
  }

  String symbolKind(String fqn) {
    return symbolKinds.getOrDefault(fqn, "class");
  }

  String stereotype(String fqn) {
    return stereotypes.getOrDefault(fqn, "unknown");
  }

  boolean isInterface(String fqn) {
    return "interface".equals(symbolKind(fqn));
  }

  Optional<FunctionEntry> function(String key) {
    return Optional.ofNullable(functionsByKey.get(key));
  }

  boolean hasFunction(String key) {
    return functionsByKey.containsKey(key);
  }

  Optional<FunctionEntry> functionByAst(com.github.javaparser.ast.Node node) {
    return Optional.ofNullable(functionsByAst.get(node));
  }

  List<FunctionEntry> methods(String ownerFqn, String name) {
    List<FunctionEntry> entries =
        new ArrayList<>(
            methodsByOwnerName.getOrDefault(ownerFqn + "#" + name, List.of()));
    entries.sort(java.util.Comparator.comparing(FunctionEntry::key));
    return Collections.unmodifiableList(entries);
  }

  List<FunctionEntry> constructors(String ownerFqn) {
    List<FunctionEntry> entries = new ArrayList<>(constructorsByOwner.getOrDefault(ownerFqn, List.of()));
    entries.sort(java.util.Comparator.comparing(FunctionEntry::key));
    return Collections.unmodifiableList(entries);
  }
}
