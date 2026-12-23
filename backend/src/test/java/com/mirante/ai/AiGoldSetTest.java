package com.mirante.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Validação offline do gold set e das métricas do harness de avaliação (sem rede/LLM). */
class AiGoldSetTest {

  @Test
  void loadsVersionedSyntheticGoldSet() throws Exception {
    AiEvaluationSupport.GoldSet goldSet =
        AiEvaluationSupport.loadGoldSet(Path.of(AiEvaluationSupport.DEFAULT_GOLD_SET_RESOURCE));

    assertThat(goldSet.version()).isEqualTo(1);
    assertThat(goldSet.name()).isEqualTo("rule-facts-demo-v1");
    assertThat(goldSet.cases())
        .extracting(AiEvaluationSupport.GoldCase::id)
        .containsExactly(
            "module-primary",
            "flow-primary",
            "finding-primary",
            "question-query-in-loop",
            "question-orders-endpoint");
    assertThat(goldSet.cases())
        .extracting(AiEvaluationSupport.GoldCase::kind)
        .containsExactly("module", "flow", "finding", "question", "question");
    assertThat(goldSet.cases()).allSatisfy(item -> {
      assertThat(item.expectedStatus()).isEqualTo("answered");
      assertThat(item.expectedEvidencePaths()).isNotEmpty();
    });
  }

  @Test
  void rejectsInvalidGoldSetAndCaseDefinitions() {
    AiEvaluationSupport.GoldCase valid =
        new AiEvaluationSupport.GoldCase(
            "case-1",
            "module",
            "first",
            null,
            "answered",
            List.of("src/main/java/Example.java"));

    assertThatThrownBy(() -> new AiEvaluationSupport.GoldSet(1, "gold", List.of(valid, valid)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("duplicado");
    assertThatThrownBy(
            () ->
                new AiEvaluationSupport.GoldCase(
                    "question-empty", "question", null, "   ", "answered", List.of("a.java")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new AiEvaluationSupport.GoldCase(
                    "unknown-kind", "unknown", "first", null, "answered", List.of("a.java")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new AiEvaluationSupport.GoldCase(
                    "no-evidence", "finding", "first", null, "answered", List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void parsesDiscardGapsAndNormalizesQuoteChecks() {
    AiEvaluationSupport.GapCounts gaps =
        AiEvaluationSupport.parseGaps(
            List.of(
                "contexto truncado",
                "2 citação(ões) inválida(s) descartada(s)",
                "1 afirmação(ões) sem citação válida descartada(s)",
                "1 citação(ões) inválida(s) descartada(s)"));

    assertThat(gaps.invalidCitations()).isEqualTo(3);
    assertThat(gaps.droppedClaims()).isEqualTo(1);
    assertThat(AiEvaluationSupport.isQuoteVerbatim("linha 1\r\nlinha 2", "a\nlinha 1\nlinha 2\nb"))
        .isTrue();
    assertThat(AiEvaluationSupport.isQuoteVerbatim("linha ausente", "linha 1\nlinha 2")).isFalse();
    assertThat(
            AiEvaluationSupport.matchesExpectedPath(
                "src/main/java/com/example/OrderService.java",
                List.of("src/main/java/com/example/OrderService.java")))
        .isTrue();
    assertThat(
            AiEvaluationSupport.matchesExpectedPath(
                "src/main/java/com/example/Other.java",
                List.of("src/main/java/com/example/OrderService.java")))
        .isFalse();
  }
}
