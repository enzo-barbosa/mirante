package com.mirante.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.correlation.FactsArtifact;
import com.mirante.correlation.FactsValidator;
import com.mirante.correlation.ModelCorrelationService;
import com.mirante.flow.FlowBuilder;
import com.mirante.model.ModelArtifact;
import com.mirante.model.ModelFinding;
import com.mirante.support.RuleFactsDemo;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

class RuleEngineWorkerFixtureTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @TempDir Path tempDir;

  @Test
  void appliesRulesOverRealWorkerRuleFactsFixtureDeterministically() throws Exception {
    String json = RuleFactsDemo.factsJson(tempDir.resolve("facts.json"));
    FactsArtifact facts = MAPPER.readValue(json, FactsArtifact.class);
    FactsValidator.validate(facts);
    ModelArtifact model = new ModelCorrelationService(new FlowBuilder()).correlate(facts);
    assertThat(model.findings()).isEmpty();

    RuleEngine engine = new RuleEngine();
    RuleResult first = engine.apply(model, List.of(facts));
    RuleResult second = engine.apply(model, List.of(facts));
    assertThat(MAPPER.writeValueAsString(first.model()))
        .isEqualTo(MAPPER.writeValueAsString(second.model()));
    assertThat(first.rulesetVersion()).isEqualTo(RuleRegistry.rulesetVersion());
    assertThat(first.rulesetVersion()).isEqualTo("7b9b1d60dfe27986");

    List<ModelFinding> findings = first.model().findings();
    assertThat(findings)
        .extracting(f -> f.ruleId() + ":" + f.key())
        .isSorted()
        .doesNotHaveDuplicates();
    assertThat(findings).hasSize(6);
    assertThat(findings.stream().map(ModelFinding::ruleId).collect(Collectors.toSet()))
        .containsExactlyInAnyOrder("PERF-001", "PERF-003", "PERF-004", "PERF-005");
    assertThat(findings.stream().filter(f -> f.ruleId().equals("PERF-001")).toList())
        .hasSize(3)
        .allSatisfy(
            f -> {
              assertThat(f.confidence()).isEqualTo("high");
              assertThat(f.category()).isEqualTo("risk_pattern");
              assertThat(f.evidenceIds()).isNotEmpty();
            });
    assertThat(findings.stream().filter(f -> f.ruleId().equals("PERF-002")).toList()).isEmpty();
    assertThat(findings.stream().filter(f -> f.ruleId().equals("PERF-003")).findFirst().orElseThrow())
        .satisfies(
            f -> {
              assertThat(f.category()).isEqualTo("opportunity");
              assertThat(f.confidence()).isEqualTo("medium");
            });
    assertThat(findings.stream().filter(f -> f.ruleId().equals("PERF-004")).findFirst().orElseThrow())
        .satisfies(
            f -> {
              assertThat(f.confidence()).isEqualTo("high");
              assertThat(f.anchors().flowKeys()).isNotEmpty();
            });
    assertThat(findings.stream().filter(f -> f.ruleId().equals("PERF-005")).findFirst().orElseThrow())
        .satisfies(f -> assertThat(f.confidence()).isEqualTo("high"));

    Set<String> evidenceIds = model.evidence().stream().map(e -> e.id()).collect(Collectors.toSet());
    Set<String> nodeKeys = model.nodes().stream().map(n -> n.key()).collect(Collectors.toSet());
    Set<String> edgeKeys = model.edges().stream().map(e -> e.key()).collect(Collectors.toSet());
    Set<String> flowKeys = model.flows().stream().map(f -> f.key()).collect(Collectors.toSet());
    for (ModelFinding finding : findings) {
      assertThat(evidenceIds).containsAll(finding.evidenceIds());
      assertThat(nodeKeys).containsAll(finding.anchors().nodeKeys());
      assertThat(edgeKeys).containsAll(finding.anchors().edgeKeys());
      assertThat(flowKeys).containsAll(finding.anchors().flowKeys());
      assertThat(finding.verification()).isNotEmpty();
      assertThat(finding.assumptions()).isNotEmpty();
      assertThat(finding.recommendation().action()).isNotBlank();
      assertThat(finding.recommendation().expectedBenefit()).isNotBlank();
      assertThat(finding.recommendation().risks()).isNotEmpty();
      assertThat(finding.refutation()).isNotEmpty();
    }
    assertThat(first.model().coverage().metrics())
        .containsEntry("model.findings", 6)
        .containsEntry("rules.evaluated", 5)
        .containsEntry("rules.errors", 0)
        .containsEntry("rules.skipped_low_confidence", 0)
        .containsEntry("rules.findings.PERF-001", 3)
        .containsEntry("rules.findings.PERF-002", 0)
        .containsEntry("rules.findings.PERF-003", 1)
        .containsEntry("rules.findings.PERF-004", 1)
        .containsEntry("rules.findings.PERF-005", 1);
    assertThat(first.model().diagnostics()).isEmpty();
  }
}
