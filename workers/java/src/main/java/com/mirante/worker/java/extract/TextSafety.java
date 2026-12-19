package com.mirante.worker.java.extract;

/** Limites e sanitização de texto não confiável usados na extração. */
public final class TextSafety {

  private TextSafety() {}

  public static String sanitize(String raw, int maxChars) {
    if (raw == null) return "";
    StringBuilder out = new StringBuilder(Math.min(raw.length(), maxChars + 3));
    int count = 0;
    for (int i = 0; i < raw.length() && count < maxChars; i++) {
      char c = raw.charAt(i);
      if (c == '\n' || c == '\r' || c == '\t') {
        c = ' ';
      } else if (Character.isISOControl(c)) {
        c = '?';
      }
      out.append(c);
      count++;
    }
    if (raw.length() > maxChars) out.append("...");
    return out.toString();
  }

  /** Converte CamelCase em snake_case (heurística spring-naming-to-table v1). */
  public static String camelToSnake(String name) {
    if (name == null || name.isEmpty()) return "";
    StringBuilder out = new StringBuilder(name.length() + 4);
    for (int i = 0; i < name.length(); i++) {
      char current = name.charAt(i);
      if (i > 0 && Character.isUpperCase(current)) {
        char previous = name.charAt(i - 1);
        boolean previousLowerOrDigit =
            Character.isLowerCase(previous) || Character.isDigit(previous);
        boolean acronymBoundary =
            Character.isUpperCase(previous)
                && i + 1 < name.length()
                && Character.isLowerCase(name.charAt(i + 1));
        if (previousLowerOrDigit || acronymBoundary) out.append('_');
      }
      out.append(Character.toLowerCase(current));
    }
    return out.toString();
  }
}
