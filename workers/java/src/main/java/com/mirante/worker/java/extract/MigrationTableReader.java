package com.mirante.worker.java.extract;

import com.mirante.worker.java.facts.DiagnosticFact;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.KeyFactory;
import com.mirante.worker.java.facts.NodeFact;
import com.mirante.worker.java.facts.Span;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Extrai tabelas de CREATE TABLE das migrations Flyway (src/main/resources/db/migration). */
public final class MigrationTableReader {

  private static final Pattern CREATE_TABLE =
      Pattern.compile(
          "(?i)\\bCREATE\\s+(?:OR\\s+REPLACE\\s+)?(?:UNLOGGED\\s+)?(?:TEMP(?:ORARY)?\\s+)?TABLE\\s+"
              + "(?:IF\\s+NOT\\s+EXISTS\\s+)?"
              + "((?:\"[^\"]+\"|[A-Za-z_][A-Za-z0-9_$]*)"
              + "(?:\\s*\\.\\s*(?:\"[^\"]+\"|[A-Za-z_][A-Za-z0-9_$]*))?)");

  private MigrationTableReader() {}

  public record TableRef(String key, String schema, String name) {}

  public static List<TableRef> read(Path root, String moduleKey, FactCollector collector) {
    return read(root, root, moduleKey, collector);
  }

  public static List<TableRef> read(
      Path snapshotRoot, Path moduleRoot, String moduleKey, FactCollector collector) {
    Path dir = moduleRoot.resolve("src/main/resources/db/migration");
    String dirRelative = Span.normalizeRelative(snapshotRoot, dir);
    if (Files.isSymbolicLink(dir)) {
      collector.addDiagnostic(
          new DiagnosticFact(
              "FILE_SYMLINK_IGNORED",
              "warning",
              "Diretório de migrations é symlink; ignorado",
              dirRelative,
              null,
              null,
              null,
              null,
              null));
      return List.of();
    }
    if (!Files.isDirectory(dir)) return List.of();
    List<Path> entries;
    try (Stream<Path> stream = Files.walk(dir)) {
      entries =
          stream
              .filter(p -> !p.equals(dir))
              .sorted(
                  (a, b) ->
                      Span.normalizeRelative(snapshotRoot, a)
                          .compareTo(Span.normalizeRelative(snapshotRoot, b)))
              .toList();
    } catch (Exception e) {
      collector.addDiagnostic(
          new DiagnosticFact(
              "MIGRATION_READ_ERROR",
              "warning",
              "Falha ao listar migrations: " + e.getClass().getSimpleName(),
              dirRelative,
              null,
              null,
              null,
              null,
              null));
      return List.of();
    }
    List<Path> sqlFiles = new ArrayList<>();
    for (Path entry : entries) {
      String relative = Span.normalizeRelative(snapshotRoot, entry);
      if (Files.isSymbolicLink(entry)) {
        collector.addDiagnostic(
            new DiagnosticFact(
                "FILE_SYMLINK_IGNORED",
                "warning",
                "Symlink ignorado na leitura de migrations",
                relative,
                null,
                null,
                null,
                null,
                null));
        continue;
      }
      if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)
          && entry.getFileName().toString().endsWith(".sql")) {
        sqlFiles.add(entry);
      }
    }
    List<TableRef> refs = new ArrayList<>();
    for (Path file : sqlFiles) {
      String relative = Span.normalizeRelative(snapshotRoot, file);
      String sql;
      try {
        long size = Files.size(file);
        if (size > ExtractionLimits.MAX_TEXT_FILE_BYTES) {
          Map<String, Object> details = new TreeMap<>();
          details.put("bytes", size);
          details.put("maxBytes", ExtractionLimits.MAX_TEXT_FILE_BYTES);
          collector.addDiagnostic(
              new DiagnosticFact(
                  "MIGRATION_FILE_TOO_LARGE",
                  "warning",
                  "Migration acima do limite de tamanho; ignorada",
                  relative,
                  null,
                  null,
                  null,
                  null,
                  details));
          continue;
        }
        sql = Files.readString(file, StandardCharsets.UTF_8);
      } catch (Exception e) {
        collector.addDiagnostic(
            new DiagnosticFact(
                "MIGRATION_READ_ERROR",
                "warning",
                "Falha ao ler migration: " + e.getClass().getSimpleName(),
                relative,
                null,
                null,
                null,
                null,
                null));
        continue;
      }
      String masked = maskCommentsAndStrings(sql);
      Matcher matcher = CREATE_TABLE.matcher(masked);
      while (matcher.find()) {
        Identifier identifier = parseIdentifier(matcher.group(1));
        if (identifier.tableName().isBlank()) continue;
        String key = KeyFactory.tableKey(identifier.schema(), identifier.tableName());
        Map<String, Object> metadata = new TreeMap<>();
        metadata.put("schema", identifier.schema());
        metadata.put("name", identifier.tableName());
        metadata.put("origin", "migration");
        NodeFact node =
            new NodeFact(
                key,
                "table",
                identifier.tableName(),
                identifier.schema() + "." + identifier.tableName(),
                "sql",
                moduleKey,
                null,
                "direct",
                null,
                metadata,
                List.of(Span.atMatch(relative, sql, matcher, "migration")));
        collector.addNode(node);
        refs.add(new TableRef(key, identifier.schema(), identifier.tableName()));
      }
    }
    return refs;
  }

  private record Identifier(String schema, String tableName) {}

  private static Identifier parseIdentifier(String raw) {
    List<String> parts = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    boolean quoted = false;
    for (int i = 0; i < raw.length(); i++) {
      char c = raw.charAt(i);
      if (c == '"') {
        if (quoted && i + 1 < raw.length() && raw.charAt(i + 1) == '"') {
          current.append("\"\"");
          i++;
        } else {
          current.append('"');
          quoted = !quoted;
        }
      } else if (c == '.' && !quoted) {
        parts.add(current.toString().trim());
        current.setLength(0);
      } else if (!Character.isWhitespace(c) || quoted) {
        current.append(c);
      }
    }
    parts.add(current.toString().trim());
    if (parts.isEmpty()) return new Identifier("public", "");
    String table = normalizePart(parts.get(parts.size() - 1));
    String schema = parts.size() >= 2 ? normalizePart(parts.get(parts.size() - 2)) : "public";
    if (schema.isBlank()) schema = "public";
    return new Identifier(schema, table);
  }

  /** PostgreSQL dobra identificadores sem aspas para minúsculo; entre aspas preserva o texto. */
  private static String normalizePart(String rawPart) {
    String part = rawPart.trim();
    if (part.length() >= 2 && part.startsWith("\"") && part.endsWith("\"")) {
      return part.substring(1, part.length() - 1).replace("\"\"", "\"");
    }
    return part.toLowerCase(java.util.Locale.ROOT);
  }

  /** Mascara comentários e literais string preservando tamanho/linhas para manter offsets. */
  static String maskCommentsAndStrings(String sql) {
    char[] out = sql.toCharArray();
    int n = sql.length();
    int i = 0;
    while (i < n) {
      if (i + 1 < n && sql.charAt(i) == '-' && sql.charAt(i + 1) == '-') {
        while (i < n && sql.charAt(i) != '\n') {
          out[i] = ' ';
          i++;
        }
      } else if (i + 1 < n && sql.charAt(i) == '/' && sql.charAt(i + 1) == '*') {
        out[i] = ' ';
        out[i + 1] = ' ';
        i += 2;
        while (i < n) {
          if (i + 1 < n && sql.charAt(i) == '*' && sql.charAt(i + 1) == '/') {
            out[i] = ' ';
            out[i + 1] = ' ';
            i += 2;
            break;
          }
          if (sql.charAt(i) != '\n') out[i] = ' ';
          i++;
        }
      } else if (sql.charAt(i) == '\'') {
        out[i] = ' ';
        i++;
        while (i < n) {
          char c = sql.charAt(i);
          if (c == '\'') {
            out[i] = ' ';
            i++;
            if (i < n && sql.charAt(i) == '\'') {
              out[i] = ' ';
              i++;
              continue;
            }
            break;
          }
          if (c != '\n') out[i] = ' ';
          i++;
        }
      } else {
        i++;
      }
    }
    return new String(out);
  }
}
