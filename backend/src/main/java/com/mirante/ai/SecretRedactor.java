package com.mirante.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Redaction conservadora de segredos em trechos e metadados enviados ao contexto de IA. */
public final class SecretRedactor {

  public static final String PLACEHOLDER = "[REDACTADO]";

  private static final Pattern AUTH_HEADER =
      Pattern.compile("(?i)([\"']?\\bauthorization[\"']?\\s*[:=]\\s*)([^\\r\\n]+)");

  private static final Pattern KEY_VALUE =
      Pattern.compile(
          "(?i)([\"']?(?:password|passwd|pwd|secret|client[_ -]?secret|token|access[_ -]?token|"
              + "refresh[_ -]?token|auth[_ -]?token|api[_ -]?key|apikey|access[_ -]?key|"
              + "private[_ -]?key|authorization|credential(?:s)?|connection[_ -]?string|"
              + "database[_ -]?password)[\"']?\\s*[:=]\\s*)"
              + "(?:\"[^\"]*\"|'[^']*'|[^\\s,;]+)");

  private static final Pattern BEARER =
      Pattern.compile("(?i)(\\bBearer\\s+)[A-Za-z0-9._~+/=-]+");

  private static final Pattern URL_CREDENTIALS =
      Pattern.compile("(?i)(\\b[a-z][a-z0-9+.-]*://)([^/\\s:@]+):([^/\\s@]+)@");

  private static final Pattern PRIVATE_KEY_MARKER =
      Pattern.compile("(?i)-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----.*");

  private static final Pattern TOKEN_PREFIXES =
      Pattern.compile(
          "(?i)(?:\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b|\\bgh[pousr]_[A-Za-z0-9]{20,}\\b|"
              + "\\bsk-[A-Za-z0-9_-]{16,}\\b|"
              + "\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\b)");

  private static final Set<String> SENSITIVE_BASENAMES =
      Set.of(
          ".npmrc",
          ".pypirc",
          ".netrc",
          ".htpasswd",
          ".pgpass",
          "id_rsa",
          "id_dsa",
          "id_ecdsa",
          "id_ed25519");

  private static final Set<String> SENSITIVE_EXTENSIONS =
      Set.of(".pem", ".key", ".p12", ".pfx", ".jks", ".keystore");

  private SecretRedactor() {}

  public record Result(String text, int redactions) {}

  public static Result redact(String value) {
    if (value == null || value.isEmpty()) return new Result(value == null ? "" : value, 0);
    String current = value;
    int total = 0;
    for (Pattern pattern : List.of(AUTH_HEADER, KEY_VALUE, BEARER, URL_CREDENTIALS, PRIVATE_KEY_MARKER, TOKEN_PREFIXES)) {
      Matcher matcher = pattern.matcher(current);
      StringBuilder out = new StringBuilder();
      int count = 0;
      while (matcher.find()) {
        count++;
        String replacement =
            pattern == PRIVATE_KEY_MARKER || pattern == TOKEN_PREFIXES
                ? PLACEHOLDER
                : matcher.groupCount() >= 1
                    ? Matcher.quoteReplacement(matcher.group(1)) + PLACEHOLDER
                    : PLACEHOLDER;
        if (pattern == URL_CREDENTIALS) {
          replacement =
              Matcher.quoteReplacement(matcher.group(1)) + PLACEHOLDER + "@";
        }
        matcher.appendReplacement(out, replacement);
      }
      matcher.appendTail(out);
      current = out.toString();
      total += count;
    }
    return new Result(current, total);
  }

  public record ObjectResult(Object value, int redactions) {}

  @SuppressWarnings("unchecked")
  public static ObjectResult redactObject(Object value) {
    if (value instanceof String string) {
      Result result = redact(string);
      return new ObjectResult(result.text(), result.redactions());
    }
    if (value instanceof Map<?, ?> map) {
      TreeMap<String, Object> out = new TreeMap<>();
      int count = 0;
      List<Map.Entry<?, ?>> entries = new ArrayList<>(map.entrySet());
      entries.sort((a, b) -> String.valueOf(a.getKey()).compareTo(String.valueOf(b.getKey())));
      for (Map.Entry<?, ?> entry : entries) {
        String key = String.valueOf(entry.getKey());
        if (isSensitiveKey(key)) {
          out.put(key, PLACEHOLDER);
          count++;
        } else {
          ObjectResult nested = redactObject(entry.getValue());
          out.put(key, nested.value());
          count += nested.redactions();
        }
      }
      return new ObjectResult(out, count);
    }
    if (value instanceof List<?> list) {
      List<Object> out = new ArrayList<>(list.size());
      int count = 0;
      for (Object item : list) {
        ObjectResult nested = redactObject(item);
        out.add(nested.value());
        count += nested.redactions();
      }
      return new ObjectResult(out, count);
    }
    return new ObjectResult(value, 0);
  }

  public static boolean isSensitiveKey(String key) {
    if (key == null) return false;
    String normalized = key.toLowerCase(Locale.ROOT).replace("-", "_");
    return normalized.contains("password")
        || normalized.contains("passwd")
        || normalized.equals("pwd")
        || normalized.contains("secret")
        || normalized.endsWith("token")
        || normalized.contains("api_key")
        || normalized.contains("apikey")
        || normalized.contains("access_key")
        || normalized.contains("private_key")
        || normalized.equals("authorization")
        || normalized.contains("credential");
  }

  public static boolean isSensitivePath(String path) {
    if (path == null || path.isBlank()) return true;
    String normalized = path.replace('\\', '/').toLowerCase(Locale.ROOT);
    String[] segments = normalized.split("/");
    String basename = segments[segments.length - 1];
    if (basename.equals(".env") || basename.startsWith(".env.") || basename.endsWith(".env")) {
      return true;
    }
    if (SENSITIVE_BASENAMES.contains(basename)) return true;
    for (String extension : SENSITIVE_EXTENSIONS) {
      if (basename.endsWith(extension)) return true;
    }
    if (basename.startsWith("id_rsa")
        || basename.startsWith("id_dsa")
        || basename.startsWith("id_ecdsa")
        || basename.startsWith("id_ed25519")) {
      return true;
    }
    return basename.contains("secret") || basename.contains("credential");
  }
}
