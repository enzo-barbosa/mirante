package com.mirante.worker.java.facts;

/** Utilitário de spans 1-based (linha/coluna) e caminhos relativos com '/' para evidência. */
public final class Span {

  private Span() {}

  public record LineCol(int line, int col) {}

  public static LineCol lineColAt(String text, int offset) {
    if (offset < 0) offset = 0;
    if (offset > text.length()) offset = text.length();
    int line = 1;
    int col = 1;
    for (int i = 0; i < offset; i++) {
      if (text.charAt(i) == '\n') {
        line++;
        col = 1;
      } else {
        col++;
      }
    }
    return new LineCol(line, col);
  }

  public static Evidence fromOffsets(
      String relativePath, String text, int startOffset, int endOffset, String sourceType) {
    LineCol start = lineColAt(text, startOffset);
    LineCol end = lineColAt(text, Math.max(startOffset, endOffset));
    return new Evidence(
        relativePath, start.line(), start.col(), end.line(), end.col(), sourceType, null);
  }

  public static Evidence atMatch(
      String relativePath, String text, java.util.regex.Matcher matcher, String sourceType) {
    return fromOffsets(
        relativePath, text, matcher.start(), Math.max(matcher.start(), matcher.end() - 1), sourceType);
  }

  /** Localiza a primeira ocorrência textual e retorna evidência; fallback linha 1 coluna 1. */
  public static Evidence atText(String relativePath, String text, String needle, String sourceType) {
    int idx = needle == null || needle.isEmpty() ? -1 : text.indexOf(needle);
    if (idx < 0) idx = 0;
    int end =
        Math.max(
            idx, Math.min(text.length() - 1, idx + Math.max(0, needle == null ? 0 : needle.length() - 1)));
    return fromOffsets(relativePath, text, idx, end, sourceType);
  }

  public static String normalizeRelative(java.nio.file.Path root, java.nio.file.Path file) {
    return root.relativize(file).toString().replace('\\', '/');
  }
}
