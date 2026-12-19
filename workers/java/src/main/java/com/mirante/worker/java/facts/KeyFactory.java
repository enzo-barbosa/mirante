package com.mirante.worker.java.facts;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Gera chaves determinísticas de nós/arestas conforme docs/arquitetura/analisadores.md. */
public final class KeyFactory {

  private KeyFactory() {}

  public static String moduleKey(String groupId, String artifactId) {
    String g = groupId == null || groupId.isBlank() ? "_" : groupId;
    return "module:maven:" + g + ":" + artifactId;
  }

  public static String typeKey(String fullyQualifiedName) {
    return "type:java:" + fullyQualifiedName;
  }

  public static String functionKey(String ownerFqn, String methodName, String paramTypes) {
    return "function:java:" + ownerFqn + "#" + methodName + "(" + paramTypes + ")";
  }

  public static String endpointKey(String httpMethod, String path) {
    return "endpoint:http:" + httpMethod + ":" + path;
  }

  public static String tableKey(String schema, String tableName) {
    return "table:postgres:" + schema + "." + tableName;
  }

  /**
   * Chave de nó {@code unresolved} para um símbolo não resolvido (sem linha/coluna). A identidade
   * canônica é o FQN do import explícito quando existe, senão o nome-fonte normalizado.
   */
  public static String unresolvedKey(String language, String reason, String identity) {
    return "unresolved:" + language + ":" + reason + ":" + sha256Hex(identity).substring(0, 16);
  }

  public static String edgeKey(String kind, String fromKey, String toKey, String discriminator) {
    String input = fromKey + "\n" + toKey + "\n" + kind + "\n" + (discriminator == null ? "" : discriminator);
    return "edge:" + kind + ":" + sha256Hex(input).substring(0, 24);
  }

  public static String sha256Hex(String text) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 indisponível", e);
    }
  }
}
