package com.mirante.worker.java.extract;

import com.github.javaparser.Range;
import com.github.javaparser.ast.Node;
import com.mirante.worker.java.facts.DiagnosticFact;
import com.mirante.worker.java.facts.Evidence;
import java.util.Map;
import java.util.Optional;

/** Converte ranges JavaParser (1-based, fim inclusivo) em evidência/diagnóstico do contrato. */
public final class SourceEvidence {

  private SourceEvidence() {}

  public static Evidence at(String relativePath, Node node) {
    Optional<Range> range = node == null ? Optional.empty() : node.getRange();
    if (range.isEmpty()) {
      return new Evidence(relativePath, 1, 1, 1, 1, "code", null);
    }
    Range r = range.get();
    return new Evidence(
        relativePath,
        Math.max(1, r.begin.line),
        Math.max(1, r.begin.column),
        Math.max(1, r.end.line),
        Math.max(1, r.end.column),
        "code",
        null);
  }

  public static DiagnosticFact diagnostic(
      String code,
      String severity,
      String message,
      String relativePath,
      Node node,
      Map<String, Object> details) {
    Optional<Range> range = node == null ? Optional.empty() : node.getRange();
    Integer startLine = null;
    Integer startCol = null;
    Integer endLine = null;
    Integer endCol = null;
    if (range.isPresent()) {
      startLine = Math.max(1, range.get().begin.line);
      startCol = Math.max(1, range.get().begin.column);
      endLine = Math.max(1, range.get().end.line);
      endCol = Math.max(1, range.get().end.column);
    }
    return new DiagnosticFact(
        code, severity, message, relativePath, startLine, startCol, endLine, endCol, details);
  }
}
