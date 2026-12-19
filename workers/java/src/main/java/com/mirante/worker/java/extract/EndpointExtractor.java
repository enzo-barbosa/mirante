package com.mirante.worker.java.extract;

import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.mirante.worker.java.facts.EdgeFact;
import com.mirante.worker.java.facts.Evidence;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.KeyFactory;
import com.mirante.worker.java.facts.NodeFact;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Extrai endpoints Spring MVC literais e a relação handled_by com o método handler. */
final class EndpointExtractor {

  private static final Set<String> METHOD_MAPPINGS =
      Set.of(
          "RequestMapping",
          "GetMapping",
          "PostMapping",
          "PutMapping",
          "DeleteMapping",
          "PatchMapping");

  private static final Set<String> REQUEST_METHODS =
      Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE");

  private EndpointExtractor() {}

  private record MethodConstraint(Set<String> methods, boolean unconstrained, boolean valid) {
    static MethodConstraint any() {
      return new MethodConstraint(Set.of(), true, true);
    }

    static MethodConstraint invalid() {
      return new MethodConstraint(Set.of(), false, false);
    }

    static MethodConstraint of(String method) {
      return new MethodConstraint(Set.of(method), false, true);
    }
  }

  static void extract(
      TypeIndex.TypeInfo type,
      Map<MethodDeclaration, String> methodKeys,
      FactCollector collector) {
    TypeDeclaration<?> declaration = type.declaration();
    List<String> classPrefixes = List.of("");
    MethodConstraint classMethods = MethodConstraint.any();
    Evidence classEvidence = null;
    Optional<AnnotationExpr> classMapping =
        AnnotationSupport.find(declaration.getAnnotations(), "RequestMapping");
    if (classMapping.isPresent()) {
      AnnotationExpr annotation = classMapping.get();
      classEvidence = SourceEvidence.at(type.relativePath(), annotation);
      classPrefixes = parsePaths(type, annotation, "RequestMapping", "class", collector);
      classMethods = parseRequestMappingMethods(type, annotation, classEvidence, collector);
      if (!classMethods.valid()) return;
    }
    if (classPrefixes.isEmpty()) return;

    for (BodyDeclaration<?> member : declaration.getMembers()) {
      if (!(member instanceof MethodDeclaration method)) continue;
      String functionKey = methodKeys.get(method);
      if (functionKey == null) continue;
      for (AnnotationExpr annotation : method.getAnnotations()) {
        String annotationName = AnnotationSupport.simpleName(annotation);
        if (!METHOD_MAPPINGS.contains(annotationName)) continue;
        Evidence methodEvidence = SourceEvidence.at(type.relativePath(), annotation);
        List<String> methodPaths =
            parsePaths(type, annotation, annotationName, "method", collector);
        if (methodPaths.isEmpty()) continue;

        MethodConstraint methodMethods;
        switch (annotationName) {
          case "GetMapping" -> methodMethods = MethodConstraint.of("GET");
          case "PostMapping" -> methodMethods = MethodConstraint.of("POST");
          case "PutMapping" -> methodMethods = MethodConstraint.of("PUT");
          case "DeleteMapping" -> methodMethods = MethodConstraint.of("DELETE");
          case "PatchMapping" -> methodMethods = MethodConstraint.of("PATCH");
          default -> methodMethods =
              parseRequestMappingMethods(type, annotation, methodEvidence, collector);
        }
        if (!methodMethods.valid()) continue;

        List<String> effectiveMethods =
            combineMethods(classMethods, methodMethods, type, annotation, methodEvidence, collector);
        if (effectiveMethods == null) continue;

        List<Evidence> evidence = new ArrayList<>();
        evidence.add(methodEvidence);
        if (classEvidence != null) evidence.add(classEvidence);
        for (String prefix : classPrefixes) {
          for (String suffix : methodPaths) {
            String path = normalizePath(prefix, suffix);
            for (String httpMethod : effectiveMethods) {
              emitEndpoint(type, path, httpMethod, functionKey, evidence, collector);
            }
          }
        }
      }
    }
  }

  private static List<String> parsePaths(
      TypeIndex.TypeInfo type,
      AnnotationExpr annotation,
      String annotationName,
      String scope,
      FactCollector collector) {
    AnnotationSupport.LiteralStrings literals =
        AnnotationSupport.literalStrings(annotation, "value", "path");
    if (!literals.unresolvedHints().isEmpty()) {
      Map<String, Object> details = new TreeMap<>();
      details.put("annotation", annotationName);
      details.put("hints", literals.unresolvedHints());
      details.put("scope", scope);
      details.put("type", type.fqn());
      collector.addDiagnostic(
          SourceEvidence.diagnostic(
              "ENDPOINT_PATH_UNRESOLVED",
              "warning",
              "Path não literal em @" + annotationName + "; trecho não resolvido não gera endpoint",
              type.relativePath(),
              annotation,
              details));
    }
    if (!literals.values().isEmpty()) return literals.values();
    if (!literals.unresolvedHints().isEmpty()) return List.of();
    return List.of("");
  }

  private static MethodConstraint parseRequestMappingMethods(
      TypeIndex.TypeInfo type,
      AnnotationExpr annotation,
      Evidence evidence,
      FactCollector collector) {
    List<Expression> expressions = AnnotationSupport.attributeExpressions(annotation, "method");
    if (expressions.isEmpty()) return MethodConstraint.any();
    List<String> hints = new ArrayList<>();
    TreeSet<String> methods = new TreeSet<>();
    for (Expression expression : expressions) {
      collectRequestMethods(expression, methods, hints);
    }
    if (!hints.isEmpty()) {
      Map<String, Object> details = new TreeMap<>();
      details.put("annotation", AnnotationSupport.simpleName(annotation));
      details.put("hints", List.copyOf(hints));
      details.put("type", type.fqn());
      collector.addDiagnostic(
          SourceEvidence.diagnostic(
              "ENDPOINT_METHOD_UNRESOLVED",
              "warning",
              "Método HTTP não literal em @RequestMapping; endpoint não emitido para o trecho",
              type.relativePath(),
              annotation,
              details));
      return MethodConstraint.invalid();
    }
    if (methods.isEmpty()) return MethodConstraint.any();
    return new MethodConstraint(Set.copyOf(methods), false, true);
  }

  private static void collectRequestMethods(
      Expression expression, Set<String> methods, List<String> hints) {
    if (expression instanceof ArrayInitializerExpr array) {
      for (Expression value : array.getValues()) collectRequestMethods(value, methods, hints);
      return;
    }
    if (expression instanceof FieldAccessExpr fieldAccess) {
      String method = fieldAccess.getNameAsString();
      String scope = fieldAccess.getScope().toString();
      boolean requestMethodScope =
          "RequestMethod".equals(scope) || scope.endsWith(".RequestMethod");
      if (requestMethodScope && REQUEST_METHODS.contains(method)) {
        methods.add(method);
      } else {
        hints.add(TextSafety.sanitize(expression.toString(), 120));
      }
      return;
    }
    if (expression instanceof NameExpr nameExpr && REQUEST_METHODS.contains(nameExpr.getNameAsString())) {
      methods.add(nameExpr.getNameAsString());
      return;
    }
    hints.add(TextSafety.sanitize(expression.toString(), 120));
  }

  private static List<String> combineMethods(
      MethodConstraint classMethods,
      MethodConstraint methodMethods,
      TypeIndex.TypeInfo type,
      AnnotationExpr annotation,
      Evidence evidence,
      FactCollector collector) {
    if (classMethods.unconstrained() && methodMethods.unconstrained()) return List.of("ANY");
    if (classMethods.unconstrained()) return List.copyOf(methodMethods.methods());
    if (methodMethods.unconstrained()) return List.copyOf(classMethods.methods());
    TreeSet<String> intersection = new TreeSet<>(classMethods.methods());
    intersection.retainAll(methodMethods.methods());
    if (intersection.isEmpty()) {
      Map<String, Object> details = new TreeMap<>();
      details.put("annotation", AnnotationSupport.simpleName(annotation));
      details.put("classMethods", List.copyOf(classMethods.methods()));
      details.put("methodMethods", List.copyOf(methodMethods.methods()));
      details.put("type", type.fqn());
      collector.addDiagnostic(
          SourceEvidence.diagnostic(
              "ENDPOINT_METHOD_CONFLICT",
              "warning",
              "Método HTTP do mapping de classe e do método não têm interseção; endpoint não emitido",
              type.relativePath(),
              annotation,
              details));
      return null;
    }
    return List.copyOf(intersection);
  }

  private static void emitEndpoint(
      TypeIndex.TypeInfo type,
      String path,
      String httpMethod,
      String functionKey,
      List<Evidence> evidence,
      FactCollector collector) {
    String endpointKey = KeyFactory.endpointKey(httpMethod, path);
    Map<String, Object> metadata = new TreeMap<>();
    metadata.put("httpMethod", httpMethod);
    metadata.put("path", path);
    metadata.put("framework", "spring_mvc");
    collector.addNode(
        new NodeFact(
            endpointKey,
            "endpoint",
            httpMethod + " " + path,
            null,
            "java",
            type.moduleKey(),
            null,
            "direct",
            null,
            metadata,
            evidence));
    Map<String, Object> attributes = new TreeMap<>();
    String edgeKey = KeyFactory.edgeKey("handled_by", endpointKey, functionKey, "");
    collector.addEdge(
        new EdgeFact(
            edgeKey,
            "handled_by",
            endpointKey,
            functionKey,
            "",
            "direct",
            null,
            null,
            null,
            attributes,
            evidence));
  }

  static String normalizePath(String prefix, String suffix) {
    String raw = (prefix == null ? "" : prefix) + "/" + (suffix == null ? "" : suffix);
    StringBuilder collapsed = new StringBuilder(raw.length() + 1);
    boolean previousSlash = false;
    for (int i = 0; i < raw.length(); i++) {
      char c = raw.charAt(i);
      if (c == '/') {
        if (!previousSlash) collapsed.append(c);
        previousSlash = true;
      } else {
        collapsed.append(c);
        previousSlash = false;
      }
    }
    String path = collapsed.toString();
    if (!path.startsWith("/")) path = "/" + path;
    while (path.length() > 1 && path.endsWith("/")) {
      path = path.substring(0, path.length() - 1);
    }
    return path.isEmpty() ? "/" : path;
  }
}
