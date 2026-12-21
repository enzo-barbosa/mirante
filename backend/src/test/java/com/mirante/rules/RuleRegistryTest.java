package com.mirante.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class RuleRegistryTest {

  private static final Pattern CATALOG_ROW =
      Pattern.compile(
          "^\\|\\s*`(PERF-\\d{3})`\\s*\\|\\s*`([^`]+)`\\s*\\|\\s*`([^`]+)`\\s*\\|\\s*`([^`]+)`\\s*\\|.*$");

  @Test
  void registryMatchesDocumentedCatalogAndVersionIsDeterministic() throws Exception {
    String doc =
        Files.readString(Path.of("..", "docs", "arquitetura", "regras-desempenho.md"));
    List<RuleMetadata> documented = new ArrayList<>();
    for (String line : doc.split("\\R")) {
      Matcher matcher = CATALOG_ROW.matcher(line);
      if (matcher.matches()) {
        documented.add(
            new RuleMetadata(
                matcher.group(1), matcher.group(2), matcher.group(3), matcher.group(4)));
      }
    }
    documented.sort(Comparator.comparing(RuleMetadata::id));
    assertThat(RuleRegistry.metadata()).containsExactlyElementsOf(documented);
    assertThat(RuleRegistry.metadata())
        .extracting(RuleMetadata::id)
        .containsExactly("PERF-001", "PERF-002", "PERF-003", "PERF-004", "PERF-005");
    assertThat(RuleRegistry.metadata())
        .extracting(RuleMetadata::category)
        .containsExactly("risk_pattern", "risk_pattern", "opportunity", "risk_pattern", "risk_pattern");
    assertThat(RuleRegistry.metadata()).allSatisfy(meta -> assertThat(meta.version()).isNotBlank());

    String version = RuleRegistry.rulesetVersion();
    assertThat(version).matches("[0-9a-f]{16}");
    assertThat(RuleRegistry.rulesetVersion()).isEqualTo(version);
    assertThat(doc).contains(version);
  }

  @Test
  void changingRuleVersionOrMembershipChangesRulesetVersion() {
    Rule base = RuleRegistry.rules().get(0);
    Rule changed =
        new Rule() {
          @Override
          public RuleMetadata metadata() {
            return new RuleMetadata(
                base.metadata().id(),
                base.metadata().slug(),
                "2",
                base.metadata().category());
          }

          @Override
          public RuleOutcome evaluate(RuleContext context) {
            return new RuleOutcome(List.of());
          }
        };
    List<Rule> modified = new ArrayList<>(RuleRegistry.rules());
    modified.set(0, changed);
    assertThat(RuleRegistry.rulesetVersion(modified)).isNotEqualTo(RuleRegistry.rulesetVersion());
  }
}
