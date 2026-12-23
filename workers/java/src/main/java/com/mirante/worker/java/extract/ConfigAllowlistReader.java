package com.mirante.worker.java.extract;

import com.mirante.worker.java.facts.DiagnosticFact;
import com.mirante.worker.java.facts.Evidence;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.RuleFacts;
import com.mirante.worker.java.facts.Span;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Lê apenas chaves allowlist de configuração de URL base (application*.properties/yml) e nunca
 * armazena/loga chaves ou valores fora da allowlist. Aceita YAML de mapeamento escalar simples.
 */
public final class ConfigAllowlistReader {

  public record ConfigValue(String key, String value, Evidence evidence) {}

  public record ConfigSnapshot(
      Map<String, ConfigValue> baseUrls, List<RuleFacts.ConfigFact> ruleConfig) {}

  private static final String OPEN_IN_VIEW_KEY = "spring.jpa.open-in-view";

  private static final Pattern YAML_KEY_VALUE =
      Pattern.compile("^(\\s*)([A-Za-z0-9_.-]+)\\s*:(?:\\s+(.*)|\\s*)$");
  private static final Pattern PROPERTIES_KEY_VALUE =
      Pattern.compile("^([^=:\\s]+)\\s*[=:]\\s*(.*)$");

  private ConfigAllowlistReader() {}

  public static Map<String, ConfigValue> read(Path root, FactCollector collector) {
    return read(root, root, collector);
  }

  public static Map<String, ConfigValue> read(
      Path snapshotRoot, Path moduleRoot, FactCollector collector) {
    return readSnapshot(snapshotRoot, moduleRoot, collector).baseUrls();
  }

  public static ConfigSnapshot readSnapshot(Path root, FactCollector collector) {
    return readSnapshot(root, root, collector);
  }

  public static ConfigSnapshot readSnapshot(
      Path snapshotRoot, Path moduleRoot, FactCollector collector) {
    Map<String, ConfigValue> values = new TreeMap<>();
    Map<String, RuleFacts.ConfigFact> ruleConfig = new TreeMap<>();
    Path dir = moduleRoot.resolve("src/main/resources");
    String dirRelative = Span.normalizeRelative(snapshotRoot, dir);
    if (Files.isSymbolicLink(dir)) {
      collector.addDiagnostic(
          new DiagnosticFact(
              "FILE_SYMLINK_IGNORED",
              "warning",
              "Diretório de recursos é symlink; config não lida",
              dirRelative,
              null,
              null,
              null,
              null,
              null));
      return new ConfigSnapshot(java.util.Collections.unmodifiableMap(new TreeMap<>(values)), List.copyOf(ruleConfig.values()));
    }
    if (!Files.isDirectory(dir)) {
      return new ConfigSnapshot(java.util.Collections.unmodifiableMap(new TreeMap<>(values)), List.copyOf(ruleConfig.values()));
    }
    List<Path> files = new ArrayList<>();
    try (Stream<Path> stream = Files.list(dir)) {
      stream
          .filter(p -> !p.equals(dir))
          .sorted(Comparator.comparing(p -> Span.normalizeRelative(snapshotRoot, p)))
          .forEach(
              p -> {
                String relative = Span.normalizeRelative(snapshotRoot, p);
                if (Files.isSymbolicLink(p)) {
                  collector.addDiagnostic(
                      new DiagnosticFact(
                          "FILE_SYMLINK_IGNORED",
                          "warning",
                          "Symlink ignorado na leitura de config",
                          relative,
                          null,
                          null,
                          null,
                          null,
                          null));
                  return;
                }
                if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)
                    && isConfigFile(p.getFileName().toString())) {
                  files.add(p);
                }
              });
    } catch (Exception e) {
      collector.addDiagnostic(
          new DiagnosticFact(
              "CONFIG_READ_ERROR",
              "warning",
              "Falha ao listar config: " + e.getClass().getSimpleName(),
              dirRelative,
              null,
              null,
              null,
              null,
              null));
      return new ConfigSnapshot(java.util.Collections.unmodifiableMap(new TreeMap<>(values)), List.copyOf(ruleConfig.values()));
    }
    for (Path file : files) {
      String relative = Span.normalizeRelative(snapshotRoot, file);
      String text;
      try {
        long size = Files.size(file);
        if (size > ExtractionLimits.MAX_TEXT_FILE_BYTES) {
          Map<String, Object> details = new TreeMap<>();
          details.put("bytes", size);
          details.put("maxBytes", ExtractionLimits.MAX_TEXT_FILE_BYTES);
          collector.addDiagnostic(
              new DiagnosticFact(
                  "CONFIG_TOO_LARGE",
                  "warning",
                  "Arquivo de config acima do limite; ignorado",
                  relative,
                  null,
                  null,
                  null,
                  null,
                  details));
          continue;
        }
        text = Files.readString(file, StandardCharsets.UTF_8);
      } catch (Exception e) {
        collector.addDiagnostic(
            new DiagnosticFact(
                "CONFIG_READ_ERROR",
                "warning",
                "Falha ao ler config: " + e.getClass().getSimpleName(),
                relative,
                null,
                null,
                null,
                null,
                null));
        continue;
      }
      List<ConfigEntry> entries =
          relative.endsWith(".properties") ? parseProperties(text) : parseYaml(text);
      String[] lines = text.split("\\R", -1);
      for (ConfigEntry entry : entries) {
        String lineText = entry.line() >= 1 && entry.line() <= lines.length ? lines[entry.line() - 1] : "";
        Evidence evidence =
            new Evidence(
                relative,
                entry.line(),
                1,
                entry.line(),
                Math.max(1, lineText.length()),
                "config",
                null);
        if (isAllowlistedKey(entry.key())) {
          Optional<ExternalUrls.BaseUrl> parsed = ExternalUrls.parseConfigBase(entry.rawValue());
          if (parsed.isEmpty()) continue;
          String normalized = parsed.get().origin() + parsed.get().basePath();
          values.put(entry.key(), new ConfigValue(entry.key(), normalized, evidence));
          continue;
        }
        if (OPEN_IN_VIEW_KEY.equals(entry.key())) {
          String raw = entry.rawValue().trim();
          String lowered = raw.toLowerCase(Locale.ROOT);
          if (!lowered.equals("true") && !lowered.equals("false")) continue;
          ruleConfig.put(
              OPEN_IN_VIEW_KEY,
              new RuleFacts.ConfigFact(OPEN_IN_VIEW_KEY, lowered, evidence));
        }
      }
    }
    return new ConfigSnapshot(java.util.Collections.unmodifiableMap(new TreeMap<>(values)), List.copyOf(ruleConfig.values()));
  }

  private record ConfigEntry(String key, String rawValue, int line) {}

  static boolean isAllowlistedKey(String key) {
    if (key == null || key.isBlank()) return false;
    int dot = key.lastIndexOf('.');
    String segment = dot >= 0 ? key.substring(dot + 1) : key;
    String normalized =
        segment.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
    return normalized.endsWith("baseurl") || normalized.endsWith("baseuri");
  }

  private static boolean isConfigFile(String name) {
    if (name.equals("application.properties")
        || name.equals("application.yml")
        || name.equals("application.yaml")) {
      return true;
    }
    return name.matches("application-[A-Za-z0-9_.-]+\\.(properties|yml|yaml)");
  }

  private static List<ConfigEntry> parseYaml(String text) {
    List<ConfigEntry> entries = new ArrayList<>();
    List<StackKey> stack = new ArrayList<>();
    String[] lines = text.split("\\R", -1);
    for (int i = 0; i < lines.length; i++) {
      String line = stripYamlComment(lines[i]);
      String trimmed = line.trim();
      if (trimmed.isEmpty() || trimmed.equals("...")) continue;
      if (trimmed.equals("---")) {
        stack.clear();
        continue;
      }
      if (trimmed.startsWith("-") || line.startsWith("\t")) continue;
      Matcher matcher = YAML_KEY_VALUE.matcher(line);
      if (!matcher.matches()) continue;
      int indent = matcher.group(1).length();
      String key = matcher.group(2);
      String rawValue = matcher.group(3);
      while (!stack.isEmpty() && indent <= stack.get(stack.size() - 1).indent()) {
        stack.remove(stack.size() - 1);
      }
      if (rawValue == null || rawValue.isBlank()) {
        stack.add(new StackKey(indent, key));
        continue;
      }
      String scalar = unquote(rawValue.trim());
      if (scalar.isEmpty() || scalar.startsWith("${") || scalar.startsWith("|") || scalar.startsWith(">")) {
        continue;
      }
      List<String> parts = new ArrayList<>(stack.size() + 1);
      for (StackKey parent : stack) parts.add(parent.key());
      parts.add(key);
      entries.add(new ConfigEntry(String.join(".", parts), scalar, i + 1));
    }
    return entries;
  }

  private record StackKey(int indent, String key) {}

  private static List<ConfigEntry> parseProperties(String text) {
    List<ConfigEntry> entries = new ArrayList<>();
    String[] lines = text.split("\\R", -1);
    for (int i = 0; i < lines.length; i++) {
      String trimmed = lines[i].trim();
      if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) continue;
      Matcher matcher = PROPERTIES_KEY_VALUE.matcher(trimmed);
      if (!matcher.matches()) continue;
      String key = matcher.group(1).trim();
      String scalar = unquote(matcher.group(2).trim());
      if (scalar.isEmpty() || scalar.startsWith("${")) continue;
      entries.add(new ConfigEntry(key, scalar, i + 1));
    }
    return entries;
  }

  private static String stripYamlComment(String line) {
    char quote = 0;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (quote != 0) {
        if (c == '\\' && quote == '"' && i + 1 < line.length()) {
          i++;
        } else if (c == quote) {
          quote = 0;
        }
      } else if (c == '"' || c == '\'') {
        quote = c;
      } else if (c == '#' && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) {
        return line.substring(0, i);
      }
    }
    return line;
  }

  private static String unquote(String value) {
    if (value.length() >= 2
        && ((value.startsWith("\"") && value.endsWith("\""))
            || (value.startsWith("'") && value.endsWith("'")))) {
      return value.substring(1, value.length() - 1);
    }
    return value;
  }
}
