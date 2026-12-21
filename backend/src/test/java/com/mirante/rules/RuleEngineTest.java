package com.mirante.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.correlation.FactsArtifact;
import com.mirante.model.ModelArtifact;
import com.mirante.model.ModelDiagnostic;
import com.mirante.model.ModelFinding;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class RuleEngineTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static FactsArtifact.RuleFacts emptyRuleFacts() {
    return RulesTestSupport.ruleFacts(
        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
  }

  private static ModelArtifact baseModel() {
    FactsArtifact.Evidence ev = RulesTestSupport.codeEvidence("A.java", 10);
    return new RulesTestSupport.ModelBuilder()
        .evidence("ev-1", ev)
        .node("function:caller", "function", "caller", "type:Owner", null, List.of("ev-1"))
        .build();
  }

  private static ModelFinding finding(RuleMetadata metadata, String confidence, String keySuffix) {
    return RuleSupport.finding(
        metadata,
        confidence,
        keySuffix,
        "Titulo",
        "Resumo deterministico.",
        new ModelFinding.Anchors(List.of("function:caller"), List.of(), List.of()),
        List.of("ev-1"),
        List.of("Premissa."),
        List.of("Verificar."),
        new ModelFinding.Recommendation("Acao", "Beneficio", List.of("Risco")),
        List.of("Refutacao."),
        Map.of("input", "valor"));
  }

  @Test
  void lowConfidenceIsNotEmittedAndBecomesDiagnosticAndCoverage() {
    RuleMetadata metadata = new RuleMetadata("TEST-001", "low-rule", "1", "risk_pattern");
    Rule rule =
        new Rule() {
          @Override
          public RuleMetadata metadata() {
            return metadata;
          }

          @Override
          public RuleOutcome evaluate(RuleContext context) {
            return new RuleOutcome(List.of(finding(metadata, "low", "low")));
          }
        };
    RuleResult result = new RuleEngine(List.of(rule)).apply(baseModel(), List.of(RulesTestSupport.facts(emptyRuleFacts())));

    assertThat(result.model().findings()).isEmpty();
    assertThat(result.model().diagnostics()).hasSize(1);
    ModelDiagnostic diagnostic = result.model().diagnostics().get(0);
    assertThat(diagnostic.code()).isEqualTo("RULE_LOW_CONFIDENCE");
    assertThat(diagnostic.severity()).isEqualTo("warning");
    assertThat(diagnostic.producerId()).isEqualTo("rule-engine");
    assertThat(diagnostic.producerVersion()).isEqualTo("1");
    assertThat(diagnostic.details()).containsEntry("ruleId", "TEST-001").containsEntry("skipped", 1);
    assertThat(result.model().coverage().metrics())
        .containsEntry("model.findings", 0)
        .containsEntry("model.diagnostics", 1)
        .containsEntry("rules.evaluated", 1)
        .containsEntry("rules.skipped_low_confidence", 1)
        .containsEntry("rules.skipped_low_confidence.TEST-001", 1)
        .containsEntry("rules.findings.TEST-001", 0);
  }

  @Test
  void ruleErrorIsIsolatedAndOtherRulesContinue() {
    RuleMetadata badMeta = new RuleMetadata("TEST-001", "bad", "1", "risk_pattern");
    RuleMetadata goodMeta = new RuleMetadata("TEST-002", "good", "1", "opportunity");
    Rule bad =
        new Rule() {
          @Override
          public RuleMetadata metadata() {
            return badMeta;
          }

          @Override
          public RuleOutcome evaluate(RuleContext context) {
            throw new IllegalStateException("detalhe sensivel da excecao");
          }
        };
    Rule good =
        new Rule() {
          @Override
          public RuleMetadata metadata() {
            return goodMeta;
          }

          @Override
          public RuleOutcome evaluate(RuleContext context) {
            return new RuleOutcome(List.of(finding(goodMeta, "medium", "good")));
          }
        };
    RuleResult result =
        new RuleEngine(List.of(good, bad))
            .apply(baseModel(), List.of(RulesTestSupport.facts(emptyRuleFacts())));

    assertThat(result.model().findings())
        .hasSize(1)
        .allSatisfy(f -> assertThat(f.ruleId()).isEqualTo("TEST-002"));
    ModelDiagnostic error =
        result.model().diagnostics().stream()
            .filter(d -> "RULE_ERROR".equals(d.code()))
            .findFirst()
            .orElseThrow();
    assertThat(error.message()).isEqualTo("Falha ao executar regra TEST-001").doesNotContain("sensivel");
    assertThat(error.details()).containsEntry("ruleId", "TEST-001").containsEntry("errorType", "IllegalStateException");
    assertThat(result.model().coverage().metrics())
        .containsEntry("rules.errors", 1)
        .containsEntry("rules.errors.TEST-001", 1)
        .containsEntry("model.findings", 1)
        .containsEntry("rules.findings.TEST-002", 1);
  }

  @Test
  void invalidFindingBecomesRuleErrorInsteadOfPublishedOutput() {
    RuleMetadata metadata = new RuleMetadata("TEST-003", "invalid", "1", "risk_pattern");
    Rule invalid =
        new Rule() {
          @Override
          public RuleMetadata metadata() {
            return metadata;
          }

          @Override
          public RuleOutcome evaluate(RuleContext context) {
            return new RuleOutcome(
                List.of(
                    new ModelFinding(
                        "finding:TEST-003:abc",
                        "TEST-003",
                        "1",
                        "risk_pattern",
                        "high",
                        "Titulo",
                        "Resumo",
                        new ModelFinding.Anchors(List.of("function:caller"), List.of(), List.of()),
                        List.of("ev-nao-existe"),
                        List.of(),
                        List.of("Verificar"),
                        new ModelFinding.Recommendation("Acao", "Beneficio", List.of()),
                        List.of(),
                        Map.of())));
          }
        };
    RuleResult result =
        new RuleEngine(List.of(invalid))
            .apply(baseModel(), List.of(RulesTestSupport.facts(emptyRuleFacts())));
    assertThat(result.model().findings()).isEmpty();
    assertThat(result.model().diagnostics())
        .anySatisfy(
            d -> {
              assertThat(d.code()).isEqualTo("RULE_ERROR");
              assertThat(d.details()).containsEntry("ruleId", "TEST-003").containsEntry("errorType", "IllegalArgumentException");
            });
  }

  @Test
  void sortsFindingsDeterministicallyAndKeepsDiagnosticsOrdered() throws Exception {
    RuleMetadata metaB = new RuleMetadata("TEST-002", "b", "1", "risk_pattern");
    RuleMetadata metaA = new RuleMetadata("TEST-001", "a", "1", "risk_pattern");
    Rule ruleB =
        new Rule() {
          @Override
          public RuleMetadata metadata() {
            return metaB;
          }

          @Override
          public RuleOutcome evaluate(RuleContext context) {
            return new RuleOutcome(List.of(finding(metaB, "high", "z")));
          }
        };
    Rule ruleA =
        new Rule() {
          @Override
          public RuleMetadata metadata() {
            return metaA;
          }

          @Override
          public RuleOutcome evaluate(RuleContext context) {
            return new RuleOutcome(List.of(finding(metaA, "high", "b"), finding(metaA, "high", "a")));
          }
        };
    RuleEngine engine = new RuleEngine(List.of(ruleB, ruleA));
    ModelArtifact model = baseModel();
    FactsArtifact facts = RulesTestSupport.facts(emptyRuleFacts());
    RuleResult first = engine.apply(model, List.of(facts));
    RuleResult second = engine.apply(model, List.of(facts));
    assertThat(MAPPER.writeValueAsString(first.model())).isEqualTo(MAPPER.writeValueAsString(second.model()));
    assertThat(first.model().findings())
        .extracting(f -> f.ruleId() + ":" + f.key())
        .isSorted();
    assertThat(first.rulesetVersion()).isEqualTo(RuleRegistry.rulesetVersion(List.of(ruleB, ruleA)));
  }
}
