package com.mirante.worker.java.extract;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.TextBlockLiteralExpr;
import com.github.javaparser.ast.expr.ThisExpr;
import com.mirante.worker.java.facts.Evidence;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Resolve expressões de string literais/constantes/campos/@Value permitidas para URLs. */
final class JavaStringResolver {

  record ResolvedString(String value, List<Evidence> configEvidence) {}

  private static final ResolvedString UNRESOLVED = new ResolvedString(null, List.of());

  private final ProjectModel model;
  private final Map<String, ConfigAllowlistReader.ConfigValue> config;

  JavaStringResolver(ProjectModel model, Map<String, ConfigAllowlistReader.ConfigValue> config) {
    this.model = model;
    this.config = config;
  }

  ResolvedString resolve(Expression expression, TypeIndex.TypeInfo context, Node callable) {
    return resolve(expression, context, callable, new HashSet<>(), 0);
  }

  private ResolvedString resolve(
      Expression expression,
      TypeIndex.TypeInfo context,
      Node callable,
      Set<String> visiting,
      int depth) {
    if (expression == null || depth > 12) return UNRESOLVED;
    Expression expr = JavaAstSupport.unwrap(expression);
    if (expr instanceof StringLiteralExpr literal) return new ResolvedString(literal.asString(), List.of());
    if (expr instanceof TextBlockLiteralExpr textBlock) {
      return new ResolvedString(textBlock.asString(), List.of());
    }
    if (expr instanceof BinaryExpr binary && binary.getOperator() == BinaryExpr.Operator.PLUS) {
      ResolvedString left = resolve(binary.getLeft(), context, callable, visiting, depth + 1);
      if (left.value() == null) return UNRESOLVED;
      ResolvedString right = resolve(binary.getRight(), context, callable, visiting, depth + 1);
      if (right.value() == null) return UNRESOLVED;
      List<Evidence> evidence = new ArrayList<>(left.configEvidence());
      evidence.addAll(right.configEvidence());
      return new ResolvedString(left.value() + right.value(), List.copyOf(evidence));
    }
    if (expr instanceof NameExpr name) {
      return resolveName(name.getNameAsString(), context, callable, visiting, depth);
    }
    if (expr instanceof FieldAccessExpr access) {
      if (access.getScope() instanceof ThisExpr) {
        return resolveName(access.getNameAsString(), context, callable, visiting, depth);
      }
      Optional<String> typeFqn =
          model.index.resolveTypeFqn(access.getScope().toString(), context);
      if (typeFqn.isPresent()) {
        return resolveField(typeFqn.get(), access.getNameAsString(), visiting, depth);
      }
    }
    return UNRESOLVED;
  }

  private ResolvedString resolveName(
      String name,
      TypeIndex.TypeInfo context,
      Node callable,
      Set<String> visiting,
      int depth) {
    Optional<VariableDeclarator> local = JavaAstSupport.findLocal(callable, name);
    if (local.isPresent()) {
      VariableDeclarator variable = local.get();
      String visitKey = "local:" + variable.getRange().map(Object::toString).orElse("") + ":" + name;
      if (!visiting.add(visitKey)) return UNRESOLVED;
      try {
        return variable
            .getInitializer()
            .map(init -> resolve(init, context, callable, visiting, depth + 1))
            .orElse(UNRESOLVED);
      } finally {
        visiting.remove(visitKey);
      }
    }
    return resolveField(context.fqn(), name, visiting, depth);
  }

  private ResolvedString resolveField(
      String ownerFqn, String name, Set<String> visiting, int depth) {
    Optional<JavaAstSupport.FieldInfo> fieldOpt = JavaAstSupport.findField(model, ownerFqn, name);
    if (fieldOpt.isEmpty()) return UNRESOLVED;
    JavaAstSupport.FieldInfo fieldInfo = fieldOpt.get();
    String visitKey = "field:" + fieldInfo.declaringType().fqn() + ":" + name;
    if (!visiting.add(visitKey)) return UNRESOLVED;
    try {
      VariableDeclarator variable = fieldInfo.variable();
      if (variable.getInitializer().isPresent()) {
        return resolve(
            variable.getInitializer().get(),
            fieldInfo.declaringType(),
            null,
            visiting,
            depth + 1);
      }
      Optional<AnnotationExpr> valueAnnotation =
          AnnotationSupport.find(fieldInfo.field().getAnnotations(), "Value");
      if (valueAnnotation.isPresent()) {
        return fromAnnotationValue(valueAnnotation.get());
      }
      return UNRESOLVED;
    } finally {
      visiting.remove(visitKey);
    }
  }

  private ResolvedString fromAnnotationValue(AnnotationExpr annotation) {
    AnnotationSupport.LiteralStrings literals = AnnotationSupport.literalStrings(annotation, "value");
    if (!literals.unresolvedHints().isEmpty() || literals.values().isEmpty()) return UNRESOLVED;
    String raw = literals.values().get(0);
    if (raw.startsWith("${")) return resolvePlaceholder(raw);
    return new ResolvedString(raw, List.of());
  }

  /** Resolve uma string literal que contenha apenas placeholder ${chave[:default]}. */
  ResolvedString resolvePlaceholderLiteral(String raw) {
    if (raw == null) return UNRESOLVED;
    if (raw.startsWith("${")) return resolvePlaceholder(raw.trim());
    return new ResolvedString(raw, List.of());
  }

  private ResolvedString resolvePlaceholder(String raw) {
    String value = raw.trim();
    if (!value.startsWith("${") || !value.endsWith("}")) return UNRESOLVED;
    String inner = value.substring(2, value.length() - 1);
    int colon = inner.indexOf(':');
    String key = colon >= 0 ? inner.substring(0, colon) : inner;
    String defaultValue = colon >= 0 ? inner.substring(colon + 1) : null;
    if (key.isBlank()) return UNRESOLVED;
    if (ConfigAllowlistReader.isAllowlistedKey(key)) {
      ConfigAllowlistReader.ConfigValue configValue = config.get(key);
      if (configValue != null) {
        return new ResolvedString(configValue.value(), List.of(configValue.evidence()));
      }
    }
    if (defaultValue != null && !defaultValue.isBlank() && !defaultValue.startsWith("${")) {
      return new ResolvedString(defaultValue, List.of());
    }
    return UNRESOLVED;
  }
}
