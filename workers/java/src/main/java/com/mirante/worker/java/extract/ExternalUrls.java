package com.mirante.worker.java.extract;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;

/** Normalização defensiva de URLs usadas em chamadas externas (sem userinfo/query/fragment). */
public final class ExternalUrls {

  private ExternalUrls() {}

  public record BaseUrl(String protocol, String host, String origin, String basePath) {}

  public record ParsedUrl(
      String protocol, String host, String origin, String path, String target) {}

  /** Valida e normaliza uma URL base vinda de configuração allowlist (rejeita segredos/query). */
  public static Optional<BaseUrl> parseConfigBase(String raw) {
    if (raw == null) return Optional.empty();
    String value = raw.trim();
    if (!value.startsWith("http://") && !value.startsWith("https://")) return Optional.empty();
    try {
      URI uri = URI.create(value);
      if (!isHttp(uri)) return Optional.empty();
      if (uri.getRawUserInfo() != null) return Optional.empty();
      if (uri.getRawQuery() != null || uri.getRawFragment() != null) return Optional.empty();
      String host = uri.getHost();
      if (host == null || host.isBlank()) return Optional.empty();
      String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
      String hostLower = host.toLowerCase(Locale.ROOT);
      int port = uri.getPort();
      String hostPort = port > 0 ? hostLower + ":" + port : hostLower;
      String origin = scheme + "://" + hostPort;
      String path = normalizePath(uri.getRawPath());
      return Optional.of(new BaseUrl(scheme, hostPort, origin, path));
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /** Normaliza uma URL absoluta de código (descarta query/fragment/userinfo com segurança). */
  public static Optional<ParsedUrl> parseAbsolute(String raw) {
    if (raw == null) return Optional.empty();
    String value = raw.trim();
    if (!value.startsWith("http://") && !value.startsWith("https://")) return Optional.empty();
    try {
      URI uri = URI.create(value);
      if (!isHttp(uri)) return Optional.empty();
      if (uri.getRawUserInfo() != null) return Optional.empty();
      String host = uri.getHost();
      if (host == null || host.isBlank()) return Optional.empty();
      String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
      String hostLower = host.toLowerCase(Locale.ROOT);
      int port = uri.getPort();
      String hostPort = port > 0 ? hostLower + ":" + port : hostLower;
      String origin = scheme + "://" + hostPort;
      String path = normalizePath(uri.getRawPath());
      return Optional.of(new ParsedUrl(scheme, hostPort, origin, path, origin + path));
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /** Resolve URL absoluta ou relativa contra uma base normalizada (config allowlist ou literal). */
  public static Optional<ParsedUrl> resolve(String baseUrl, String relativeOrAbsolute) {
    if (relativeOrAbsolute != null) {
      String candidate = relativeOrAbsolute.trim();
      if (candidate.startsWith("http://") || candidate.startsWith("https://")) {
        return parseAbsolute(candidate);
      }
    }
    Optional<BaseUrl> parsedBase = parseConfigBase(baseUrl);
    if (parsedBase.isEmpty()) {
      // base literal de código pode ter sido normalizada sem query; parseConfigBase aceita origin+path
      parsedBase = parseBaseFromNormalized(baseUrl);
    }
    if (parsedBase.isEmpty()) return Optional.empty();
    BaseUrl base = parsedBase.get();
    String relative = normalizeRelative(relativeOrAbsolute);
    String path = joinPath(base.basePath(), relative);
    return Optional.of(
        new ParsedUrl(base.protocol(), base.host(), base.origin(), path, base.origin() + path));
  }

  /** Normaliza URL base de código preservando apenas origin + path. */
  public static Optional<BaseUrl> parseLiteralBase(String raw) {
    if (raw == null) return Optional.empty();
    String value = raw.trim();
    if (!value.startsWith("http://") && !value.startsWith("https://")) return Optional.empty();
    try {
      URI uri = URI.create(value);
      if (!isHttp(uri)) return Optional.empty();
      if (uri.getRawUserInfo() != null) return Optional.empty();
      String host = uri.getHost();
      if (host == null || host.isBlank()) return Optional.empty();
      String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
      String hostLower = host.toLowerCase(Locale.ROOT);
      int port = uri.getPort();
      String hostPort = port > 0 ? hostLower + ":" + port : hostLower;
      String origin = scheme + "://" + hostPort;
      return Optional.of(new BaseUrl(scheme, hostPort, origin, normalizePath(uri.getRawPath())));
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  private static Optional<BaseUrl> parseBaseFromNormalized(String raw) {
    return parseLiteralBase(raw);
  }

  private static boolean isHttp(URI uri) {
    String scheme = uri.getScheme();
    return scheme != null
        && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"));
  }

  static String normalizePath(String rawPath) {
    if (rawPath == null || rawPath.isBlank()) return "";
    return normalizeSlashes("/" + rawPath);
  }

  static String normalizeRelative(String rawRelative) {
    if (rawRelative == null) return "";
    String value = rawRelative.trim();
    if (value.isEmpty()) return "";
    return normalizeSlashes("/" + value);
  }

  static String joinPath(String basePath, String relative) {
    String base = basePath == null ? "" : basePath;
    String rel = relative == null ? "" : relative;
    if (rel.isEmpty()) return base;
    return normalizeSlashes(base + rel);
  }

  private static String normalizeSlashes(String raw) {
    StringBuilder collapsed = new StringBuilder(raw.length());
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
    String result = collapsed.toString();
    while (result.length() > 1 && result.endsWith("/")) {
      result = result.substring(0, result.length() - 1);
    }
    if (!result.isEmpty() && !result.startsWith("/")) result = "/" + result;
    return result.equals("/") ? "" : result;
  }
}
