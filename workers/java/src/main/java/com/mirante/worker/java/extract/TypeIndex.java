package com.mirante.worker.java.extract;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.mirante.worker.java.facts.KeyFactory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Índice dos tipos do snapshot e resolução determinística source-only de nomes de tipo (imports
 * explícitos, mesmo pacote, tipos aninhados e wildcards). Não usa classpath nem SymbolSolver.
 */
public final class TypeIndex {

  public record TypeInfo(
      String fqn,
      String simpleName,
      String packageName,
      String moduleKey,
      String relativePath,
      CompilationUnit cu,
      TypeDeclaration<?> declaration) {}

  public sealed interface Resolution permits Resolved, Unresolved {}

  public record Resolved(String fqn, String key) implements Resolution {}

  public record Unresolved(
      String key,
      String identity,
      String reason,
      String name,
      String qualifiedName,
      String hint)
      implements Resolution {}

  private record NameResolution(
      boolean resolved, String fqn, String identity, String reason, String qualifiedName) {}

  private final Map<String, TypeInfo> byFqn = new TreeMap<>();

  public TypeIndex(List<TypeInfo> types) {
    for (TypeInfo type : types) {
      byFqn.putIfAbsent(type.fqn(), type);
    }
  }

  public Optional<TypeInfo> find(String fqn) {
    return Optional.ofNullable(byFqn.get(fqn));
  }

  /** Resolve um nome de tipo-fonte para FQN de tipo do projeto, sem criar nó. */
  Optional<String> resolveTypeFqn(String rawName, TypeInfo context) {
    if (rawName == null || rawName.isBlank()) return Optional.empty();
    NameResolution resolution = resolveName(rawName, context);
    return resolution.resolved() ? Optional.of(resolution.fqn()) : Optional.empty();
  }

  public List<TypeInfo> all() {
    return List.copyOf(byFqn.values());
  }

  public Resolution resolve(ClassOrInterfaceType type, TypeInfo context) {
    String hint = TextSafety.sanitize(type.asString(), 200);
    NameResolution resolution = resolveName(type.getNameWithScope(), context);
    if (resolution.resolved()) {
      return new Resolved(resolution.fqn(), KeyFactory.typeKey(resolution.fqn()));
    }
    String reason = resolution.reason() == null ? "symbol_not_found" : resolution.reason();
    String key = KeyFactory.unresolvedKey("java", reason, resolution.identity());
    return new Unresolved(
        key,
        resolution.identity(),
        reason,
        type.getNameAsString(),
        resolution.qualifiedName(),
        hint);
  }

  private NameResolution resolveName(String rawName, TypeInfo context) {
    String name = rawName.trim();
    if (name.indexOf('.') >= 0) {
      if (byFqn.containsKey(name)) return resolved(name);
      int dot = name.indexOf('.');
      String first = name.substring(0, dot);
      String rest = name.substring(dot + 1);
      NameResolution firstResolution = resolveSimple(first, context);
      if (firstResolution.resolved()) {
        String candidate = firstResolution.fqn() + "." + rest;
        if (byFqn.containsKey(candidate)) return resolved(candidate);
        return new NameResolution(false, null, candidate, "symbol_not_found", candidate);
      }
      if (firstResolution.identity() != null
          && !firstResolution.identity().startsWith("ambiguous:")
          && Character.isUpperCase(first.charAt(0))) {
        String identity = firstResolution.identity() + "." + rest;
        return new NameResolution(
            false,
            null,
            identity,
            firstResolution.reason(),
            identity);
      }
      return new NameResolution(false, null, name, "symbol_not_found", name);
    }
    return resolveSimple(name, context);
  }

  private NameResolution resolveSimple(String simple, TypeInfo context) {
    String ownerPrefix = context.fqn();
    while (ownerPrefix.length() > context.packageName().length()) {
      String nested = ownerPrefix + "." + simple;
      if (byFqn.containsKey(nested)) return resolved(nested);
      int dot = ownerPrefix.lastIndexOf('.');
      if (dot < 0) break;
      ownerPrefix = ownerPrefix.substring(0, dot);
    }

    Map<String, String> explicitImports = new LinkedHashMap<>();
    List<String> wildcardPackages = new ArrayList<>();
    for (ImportDeclaration imp : context.cu().getImports()) {
      if (imp.isStatic()) continue;
      if (imp.isAsterisk()) {
        wildcardPackages.add(imp.getNameAsString());
      } else {
        String fqn = imp.getNameAsString();
        int dot = fqn.lastIndexOf('.');
        String simpleImported = dot >= 0 ? fqn.substring(dot + 1) : fqn;
        explicitImports.putIfAbsent(simpleImported, fqn);
      }
    }

    String imported = explicitImports.get(simple);
    if (imported != null) {
      if (byFqn.containsKey(imported)) return resolved(imported);
      return new NameResolution(false, null, imported, "symbol_not_found", imported);
    }

    String samePackage =
        context.packageName().isEmpty() ? simple : context.packageName() + "." + simple;
    if (byFqn.containsKey(samePackage)) return resolved(samePackage);

    TreeSet<String> wildcardCandidates = new TreeSet<>();
    for (String pkg : wildcardPackages) {
      String candidate = pkg + "." + simple;
      if (byFqn.containsKey(candidate)) wildcardCandidates.add(candidate);
    }
    if (wildcardCandidates.size() == 1) {
      return resolved(wildcardCandidates.iterator().next());
    }
    if (wildcardCandidates.size() > 1) {
      String identity =
          "ambiguous:" + String.join(",", wildcardCandidates) + ":" + simple;
      return new NameResolution(false, null, identity, "ambiguous", null);
    }
    return new NameResolution(false, null, simple, "symbol_not_found", null);
  }

  private static NameResolution resolved(String fqn) {
    return new NameResolution(true, fqn, fqn, null, fqn);
  }
}
