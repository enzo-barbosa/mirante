package com.mirante.worker.java.extract;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.worker.java.facts.CoverageTracker;
import com.mirante.worker.java.facts.DiagnosticFact;
import com.mirante.worker.java.facts.FactCollector;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigAndExternalUrlsTest {

  @TempDir Path tempDir;

  @Test
  void readsOnlyAllowlistedBaseUrlsFromYamlAndPropertiesAndNeverSecrets() throws IOException {
    Path root = Files.createDirectory(tempDir.resolve("root"));
    Path resources = Files.createDirectories(root.resolve("src/main/resources"));
    Files.writeString(
        resources.resolve("application.yml"),
        """
        # comentário
        payments:
          base-url: "https://pay.example.com/api" # comentário inline
          api-key: top-secret-token
          dynamic:
            base-url: ${DYNAMIC_URL}
        spring:
          datasource:
            url: jdbc:postgresql://db:5432/app?password=secret-db
            password: db-secret-password
        accounts:
          base-url: https://bad.example.com/api?token=secret-query
        ---
        ignored:
          - item
        """);
    Files.writeString(
        resources.resolve("application-dev.properties"),
        """
        # propriedades
        reports.base-url=https://props.example.com/base
        reports.base_uri="https://uri.example.com"
        other.base-url=https://user:pass@userinfo.example.com
        other.url=https://ignored.example.com
        """);
    Files.writeString(resources.resolve("notes.txt"), "payments.base-url=https://ignored.example.com\n");
    FactCollector collector = new FactCollector();

    Map<String, ConfigAllowlistReader.ConfigValue> values =
        ConfigAllowlistReader.read(root, collector);

    assertThat(collector.diagnostics()).isEmpty();
    assertThat(values.keySet())
        .containsExactlyInAnyOrder(
            "payments.base-url", "reports.base-url", "reports.base_uri");
    assertThat(values.get("payments.base-url").value())
        .isEqualTo("https://pay.example.com/api");
    assertThat(values.get("reports.base-url").value())
        .isEqualTo("https://props.example.com/base");
    assertThat(values.get("reports.base_uri").value()).isEqualTo("https://uri.example.com");
    assertThat(values.get("payments.base-url").evidence().sourceType()).isEqualTo("config");
    assertThat(values.get("payments.base-url").evidence().path())
        .isEqualTo("src/main/resources/application.yml");
    assertThat(values.get("reports.base-url").evidence().path())
        .isEqualTo("src/main/resources/application-dev.properties");
    String rendered = values.toString();
    for (String secret :
        List.of(
            "top-secret-token",
            "secret-db",
            "db-secret-password",
            "secret-query",
            "user:pass",
            "ignored.example.com",
            "DYNAMIC_URL",
            "api-key",
            "spring.datasource")) {
      assertThat(rendered).doesNotContain(secret);
    }
  }


  @Test
  void readsOnlyBooleanOpenInViewAndNeverOtherConfigOrSecrets() throws IOException {
    Path root = Files.createDirectory(tempDir.resolve("open-view-root"));
    Path resources = Files.createDirectories(root.resolve("src/main/resources"));
    Files.writeString(
        resources.resolve("application.yml"),
        """
        spring:
          jpa:
            open-in-view: "TRUE"
          datasource:
            password: open-view-secret
        payments:
          base-url: https://payments.example.com/api
          api-key: open-view-api-key
        other:
          feature: enabled-secret
        """);
    FactCollector collector = new FactCollector();

    ConfigAllowlistReader.ConfigSnapshot snapshot =
        ConfigAllowlistReader.readSnapshot(root, collector);

    assertThat(collector.diagnostics()).isEmpty();
    assertThat(snapshot.baseUrls()).containsOnlyKeys("payments.base-url");
    assertThat(snapshot.ruleConfig()).hasSize(1);
    assertThat(snapshot.ruleConfig().get(0).key()).isEqualTo("spring.jpa.open-in-view");
    assertThat(snapshot.ruleConfig().get(0).value()).isEqualTo("true");
    assertThat(snapshot.ruleConfig().get(0).evidence().sourceType()).isEqualTo("config");
    assertThat(snapshot.ruleConfig().get(0).evidence().path())
        .isEqualTo("src/main/resources/application.yml");
    assertThat(snapshot.toString())
        .doesNotContain("open-view-secret", "open-view-api-key", "enabled-secret");

    Path falseRoot = Files.createDirectory(tempDir.resolve("open-view-false"));
    Path falseResources = Files.createDirectories(falseRoot.resolve("src/main/resources"));
    Files.writeString(
        falseResources.resolve("application-dev.properties"),
        "spring.jpa.open-in-view=false\nspring.jpa.open-in-view=maybe\n");
    ConfigAllowlistReader.ConfigSnapshot falseSnapshot =
        ConfigAllowlistReader.readSnapshot(falseRoot, new FactCollector());
    assertThat(falseSnapshot.ruleConfig()).hasSize(1);
    assertThat(falseSnapshot.ruleConfig().get(0).value()).isEqualTo("false");

    Path dynamicRoot = Files.createDirectory(tempDir.resolve("open-view-dynamic"));
    Path dynamicResources = Files.createDirectories(dynamicRoot.resolve("src/main/resources"));
    Files.writeString(
        dynamicResources.resolve("application.yml"),
        "spring:\n  jpa:\n    open-in-view: ${OPEN_IN_VIEW}\n");
    assertThat(ConfigAllowlistReader.readSnapshot(dynamicRoot, new FactCollector()).ruleConfig())
        .isEmpty();
  }

  @Test
  void normalizesConfigAndLiteralUrlsAndRejectsUnsafeShapes() {
    assertThat(ConfigAllowlistReader.isAllowlistedKey("payments.base-url")).isTrue();
    assertThat(ConfigAllowlistReader.isAllowlistedKey("payments.baseUrl")).isTrue();
    assertThat(ConfigAllowlistReader.isAllowlistedKey("payments.base_uri")).isTrue();
    assertThat(ConfigAllowlistReader.isAllowlistedKey("payments.api-base-url")).isTrue();
    assertThat(ConfigAllowlistReader.isAllowlistedKey("catalogo.pncp.arquivos-base-url")).isTrue();
    assertThat(ConfigAllowlistReader.isAllowlistedKey("spring.datasource.url")).isFalse();
    assertThat(ConfigAllowlistReader.isAllowlistedKey("payments.api-key")).isFalse();
    assertThat(ConfigAllowlistReader.isAllowlistedKey("base-url.extra")).isFalse();
    assertThat(ConfigAllowlistReader.isAllowlistedKey(null)).isFalse();

    assertThat(ExternalUrls.parseConfigBase("https://API.Example.com:8443/a//b/").orElseThrow())
        .isEqualTo(
            new ExternalUrls.BaseUrl(
                "https", "api.example.com:8443", "https://api.example.com:8443", "/a/b"));
    assertThat(ExternalUrls.parseConfigBase("http://example.com/")).isPresent();
    assertThat(ExternalUrls.parseConfigBase("https://h/api?x=1")).isEmpty();
    assertThat(ExternalUrls.parseConfigBase("https://h/api#frag")).isEmpty();
    assertThat(ExternalUrls.parseConfigBase("https://user:pass@h/api")).isEmpty();
    assertThat(ExternalUrls.parseConfigBase("ftp://h/api")).isEmpty();
    assertThat(ExternalUrls.parseConfigBase("/relative")).isEmpty();
    assertThat(ExternalUrls.parseConfigBase("https://")).isEmpty();
    assertThat(ExternalUrls.parseConfigBase(null)).isEmpty();

    assertThat(ExternalUrls.parseAbsolute("https://Api.Example.com/v1/items?token=secret#frag")
            .orElseThrow()
            .target())
        .isEqualTo("https://api.example.com/v1/items");
    assertThat(ExternalUrls.parseAbsolute("https://user:pass@h/x")).isEmpty();
    assertThat(ExternalUrls.parseAbsolute("not-a-url")).isEmpty();
    assertThat(ExternalUrls.parseAbsolute("/relative")).isEmpty();

    assertThat(
            ExternalUrls.resolve("https://payments.example.com/api", "/v1/charges/1")
                .orElseThrow()
                .target())
        .isEqualTo("https://payments.example.com/api/v1/charges/1");
    assertThat(
            ExternalUrls.resolve(
                    "https://payments.example.com/api", "https://other.example.com/x?y=1")
                .orElseThrow()
                .target())
        .isEqualTo("https://other.example.com/x");
    assertThat(
            ExternalUrls.resolve("https://payments.example.com/api", "").orElseThrow().target())
        .isEqualTo("https://payments.example.com/api");
    assertThat(ExternalUrls.resolve(null, "/relative")).isEmpty();
    assertThat(ExternalUrls.resolve("https://payments.example.com/api", null).orElseThrow().target())
        .isEqualTo("https://payments.example.com/api");
  }

  @Test
  void reportsConfigLimitsReadErrorsAndSymlinksWithoutReadingOutside() throws IOException {
    Path root = Files.createDirectory(tempDir.resolve("limits-root"));
    Path resources = Files.createDirectories(root.resolve("src/main/resources"));
    Files.writeString(
        resources.resolve("application.yml"),
        "payments:\n  base-url: https://ok.example.com\n" + "#".repeat(1_048_600));
    Files.write(resources.resolve("application-bad.yml"), new byte[] {(byte) 0xC3, (byte) 0x28});
    Path outside = tempDir.resolve("outside.properties");
    Files.writeString(outside, "payments.base-url=https://outside.example.com\n");
    Files.createSymbolicLink(resources.resolve("application-prod.properties"), outside.toAbsolutePath());
    FactCollector collector = new FactCollector();

    Map<String, ConfigAllowlistReader.ConfigValue> values =
        ConfigAllowlistReader.read(root, collector);

    assertThat(values).isEmpty();
    assertThat(collector.diagnostics())
        .extracting(DiagnosticFact::code)
        .contains(
            "FILE_SYMLINK_IGNORED", "CONFIG_READ_ERROR", "CONFIG_TOO_LARGE");
    assertThat(collector.diagnostics())
        .anySatisfy(
            d -> {
              assertThat(d.code()).isEqualTo("CONFIG_TOO_LARGE");
              assertThat(d.details()).containsKeys("bytes", "maxBytes");
            });
    assertThat(collector.diagnostics())
        .anySatisfy(d -> assertThat(d.path()).endsWith("application-prod.properties"));

    Path symlinkRoot = Files.createDirectory(tempDir.resolve("symlink-root"));
    Path resourcesLink = symlinkRoot.resolve("src/main/resources");
    Files.createDirectories(resourcesLink.getParent());
    Files.createSymbolicLink(resourcesLink, tempDir.resolve("outside.properties").getParent().toAbsolutePath());
    FactCollector symlinkCollector = new FactCollector();
    assertThat(ConfigAllowlistReader.read(symlinkRoot, symlinkCollector)).isEmpty();
    assertThat(symlinkCollector.diagnostics())
        .anySatisfy(
            d -> {
              assertThat(d.code()).isEqualTo("FILE_SYMLINK_IGNORED");
              assertThat(d.path()).isEqualTo("src/main/resources");
            });
  }

  @Test
  void coverageTrackerInitializesKnownMetricsAndReturnsImmutableSnapshot() {
    CoverageTracker tracker = new CoverageTracker();
    assertThat(tracker.get(CoverageTracker.CALL_SITES)).isZero();
    assertThat(tracker.metrics().keySet()).contains(
        "java_files",
        "java_parsed",
        "call_sites",
        "calls_resolved",
        "calls_inferred",
        "calls_unresolved",
        "calls_ignored_logging",
        "calls_ambiguous_sites",
        "calls_implicit_receiver",
        "calls_project_receiver",
        "calls_project_receiver_resolved",
        "calls_project_receiver_inferred",
        "calls_project_receiver_unresolved",
        "external_calls",
        "external_urls_unresolved",
        "reads",
        "writes",
        "synthetic_functions",
        "calls_by_heuristic.lombok-accessor",
        "calls_by_heuristic.record-accessor",
        "calls_by_heuristic.spring-data-crud",
        "calls_by_heuristic.project-receiver-fallback",
        "calls_by_heuristic.logging-ignored",
        "calls_by_heuristic.http-client-pattern",
        "calls_unresolved_by_reason.symbol_not_found",
        "calls_unresolved_by_reason.ambiguous",
        "calls_unresolved_by_reason.dynamic",
        "calls_unresolved_by_reason.unsupported");
    tracker.increment(CoverageTracker.CALL_SITES);
    tracker.increment(CoverageTracker.CALL_SITES);
    assertThat(tracker.get(CoverageTracker.CALL_SITES)).isEqualTo(2);
    assertThat(tracker.get("unknown.metric")).isZero();
    assertThat(tracker.metrics().get("call_sites")).isEqualTo(2);
  }
}
