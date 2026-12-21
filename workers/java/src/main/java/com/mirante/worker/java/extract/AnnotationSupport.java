package com.mirante.worker.java.extract;

import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MemberValuePair;
import com.github.javaparser.ast.expr.NormalAnnotationExpr;
import com.github.javaparser.ast.expr.SingleMemberAnnotationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.TextBlockLiteralExpr;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Leitura determinística de anotações (sem resolver constantes/SpEL — isso vira diagnosticado). */
public final class AnnotationSupport {

  private AnnotationSupport() {}

  public record LiteralValues(List<String> values, boolean unresolved) {
    public boolean hasValue() {
      return !values.isEmpty();
    }
  }

  /** Valores literais coletados e dicas das expressões não literais encontradas. */
  public record LiteralStrings(
      List<String> values, List<String> unresolvedHints, int expressionCount) {}

  public static boolean has(List<AnnotationExpr> annotations, String simpleName) {
    return find(annotations, simpleName).isPresent();
  }

  public static Optional<AnnotationExpr> find(List<AnnotationExpr> annotations, String simpleName) {
    for (AnnotationExpr a : annotations) {
      if (simpleName(a).equals(simpleName)) return Optional.of(a);
    }
    return Optional.empty();
  }

  /** Nome simples de uma anotação, mesmo quando escrita qualificada (ex.: jakarta.persistence.Entity). */
  public static String simpleName(AnnotationExpr annotation) {
    String name = annotation.getNameAsString();
    int dot = name.lastIndexOf('.');
    return dot >= 0 ? name.substring(dot + 1) : name;
  }

  public static LiteralValues stringValues(AnnotationExpr annotation, String... memberNames) {
    LiteralStrings detailed = literalStrings(annotation, memberNames);
    return new LiteralValues(detailed.values(), !detailed.unresolvedHints().isEmpty());
  }

  public static LiteralStrings literalStrings(AnnotationExpr annotation, String... memberNames) {
    List<Expression> exprs = attributeExpressions(annotation, memberNames);
    List<String> values = new ArrayList<>();
    List<String> hints = new ArrayList<>();
    int expressionCount = 0;
    for (Expression e : exprs) {
      expressionCount += countExpressions(e);
      collectStrings(e, values, hints);
    }
    return new LiteralStrings(List.copyOf(values), List.copyOf(hints), expressionCount);
  }

  public static Optional<Boolean> booleanAttribute(AnnotationExpr annotation, String memberName) {
    List<Expression> exprs = attributeExpressions(annotation, memberName);
    if (exprs.size() != 1) return Optional.empty();
    Expression expr = exprs.get(0);
    if (expr instanceof com.github.javaparser.ast.expr.BooleanLiteralExpr literal) {
      return Optional.of(literal.getValue());
    }
    return Optional.empty();
  }

  public static List<Expression> attributeExpressions(AnnotationExpr annotation, String... memberNames) {
    List<String> names = List.of(memberNames);
    List<Expression> exprs = new ArrayList<>();
    if (annotation instanceof SingleMemberAnnotationExpr sm) {
      if (names.contains("value")) exprs.add(sm.getMemberValue());
    } else if (annotation instanceof NormalAnnotationExpr na) {
      for (MemberValuePair pair : na.getPairs()) {
        if (names.contains(pair.getNameAsString())) exprs.add(pair.getValue());
      }
    }
    return exprs;
  }

  private static int countExpressions(Expression e) {
    if (e instanceof ArrayInitializerExpr arr) {
      int count = 0;
      for (Expression v : arr.getValues()) count += countExpressions(v);
      return count;
    }
    return 1;
  }

  private static void collectStrings(Expression e, List<String> values, List<String> hints) {
    if (e instanceof StringLiteralExpr s) {
      values.add(s.asString());
      return;
    }
    if (e instanceof TextBlockLiteralExpr t) {
      values.add(t.asString());
      return;
    }
    if (e instanceof ArrayInitializerExpr arr) {
      for (Expression v : arr.getValues()) collectStrings(v, values, hints);
      return;
    }
    hints.add(TextSafety.sanitize(e.toString(), 160));
  }
}
