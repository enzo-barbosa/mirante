package com.mirante.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mirante.model.ModelFinding;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class AiContextBuilderTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final UUID RUN_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

  private static AiRunMaterial fixtureMaterial() throws Exception {
    return MAPPER.readValue(
        Files.readString(Path.of("src/test/resources/fixtures/ai/context-material.json")),
        AiRunMaterial.class);
  }

  private static AiContextBuilder builder(AiRunMaterial material) {
    return new AiContextBuilder((runId, kind, targetKey) -> Optional.ofNullable(material));
  }

  @Test
  void buildsDeterministicModuleContextWithRedactionAndAllowlist() throws Exception {
    AiContextBuilder builder = builder(fixtureMaterial());
    AiContext first = builder.build(RUN_ID, "module", "module:maven:com.example:demo", null);
    AiContext second = builder.build(RUN_ID, "module", "module:maven:com.example:demo", null);

    assertThat(first.manifest().kind()).isEqualTo("module");
    assertThat(first.manifest().targetKey()).isEqualTo("module:maven:com.example:demo");
    assertThat(first.manifest().contextVersion()).isEqualTo("1");
    assertThat(first.manifest().nodeKeys())
        .containsExactly(
            "module:maven:com.example:demo", "type:java:com.example.demo.OrderService");
    assertThat(first.manifest().edgeKeys())
        .containsExactly("edge:depends_on:module:demo->type:OrderService");
    assertThat(first.manifest().flowKeys()).containsExactly("flow:backend:demo");
    assertThat(first.manifest().findingKeys()).containsExactly("PERF-001:demo");
    assertThat(first.manifest().evidenceIds()).containsExactly("ev-aaa", "ev-module");
    assertThat(first.manifest().omittedEvidence()).isEqualTo(1);
    assertThat(first.manifest().redactions()).isEqualTo(4);
    assertThat(first.manifest().truncated()).isFalse();
    assertThat(first.manifest().estimatedTokens())
        .isPositive()
        .isLessThanOrEqualTo(AiContextBuilder.DEFAULT_TOKEN_BUDGET);
    assertThat(first.nodes().get(0).key()).isEqualTo("module:maven:com.example:demo");
    assertThat(first.nodes().get(0).metadata().get("password")).isEqualTo("[REDACTADO]");
    assertThat(first.edges().get(0).attributes().get("authorization")).isEqualTo("[REDACTADO]");
    assertThat(first.findings()).hasSize(1);
    assertThat(first.findings().get(0).inputs().get("password")).isEqualTo("[REDACTADO]");
    assertThat(first.evidence()).extracting(AiContext.ContextEvidence::id).containsExactly("ev-aaa", "ev-module");
    AiContext.ContextEvidence code =
        first.evidence().stream().filter(e -> e.id().equals("ev-aaa")).findFirst().orElseThrow();
    assertThat(code.redacted()).isTrue();
    assertThat(code.text())
        .contains("private String password = [REDACTADO];")
        .doesNotContain("= \"x\"");

    String serialized = MAPPER.writeValueAsString(first);
    String serializedAgain = MAPPER.writeValueAsString(second);
    assertThat(serialized).isEqualTo(serializedAgain);
    assertThat(serialized)
        .doesNotContain("\"password\":\"x\"")
        .doesNotContain("\"authorization\":\"x\"")
        .contains("\"password\":\"[REDACTADO]\"")
        .contains("\"authorization\":\"[REDACTADO]\"");
    assertThat(first.gaps()).containsExactly("1 evidência(s) omitida(s)");
  }

  @Test
  void truncatesByTokenBudgetAndReportsGapsExplicitly() throws Exception {
    AiContext context =
        builder(fixtureMaterial())
            .build(
                RUN_ID,
                "module",
                "module:maven:com.example:demo",
                null,
                AiContextBuilder.MIN_TOKEN_BUDGET);
    assertThat(context.manifest().tokenBudget()).isEqualTo(AiContextBuilder.MIN_TOKEN_BUDGET);
    assertThat(context.manifest().estimatedTokens())
        .isLessThanOrEqualTo(AiContextBuilder.MIN_TOKEN_BUDGET);
    assertThat(context.manifest().truncated()).isTrue();
    assertThat(context.gaps()).anyMatch(g -> g.contains("contexto truncado"));
  }

  @Test
  void supportsQuestionContextAndRejectsInvalidInputs() throws Exception {
    UUID otherRun = UUID.randomUUID();
    AiContextBuilder builder = builder(fixtureMaterial());
    AiContext context = builder.build(otherRun, "question", null, "Como funciona o pedido?");
    assertThat(context.kind()).isEqualTo("question");
    assertThat(context.targetKey()).isNull();
    assertThat(context.question()).isEqualTo("Como funciona o pedido?");
    assertThat(context.manifest().kind()).isEqualTo("question");
    assertThat(context.manifest().targetKey()).isNull();
    assertThat(context.manifest().runId()).isEqualTo(otherRun);

    assertThatThrownBy(() -> builder.build(null, "module", "module:x", null))
        .isInstanceOf(AiContextException.class)
        .extracting(e -> ((AiContextException) e).code())
        .isEqualTo("INVALID_PARAMETER");
    assertThatThrownBy(() -> builder.build(RUN_ID, "unknown", null, null))
        .isInstanceOf(AiContextException.class)
        .extracting(e -> ((AiContextException) e).code())
        .isEqualTo("INVALID_PARAMETER");
    assertThatThrownBy(() -> builder.build(RUN_ID, "module", " ", null))
        .isInstanceOf(AiContextException.class);
    assertThatThrownBy(() -> builder.build(RUN_ID, "module", "module:x", "pergunta"))
        .isInstanceOf(AiContextException.class);
    assertThatThrownBy(() -> builder.build(RUN_ID, "question", "module:x", "pergunta"))
        .isInstanceOf(AiContextException.class);
    assertThatThrownBy(() -> builder.build(RUN_ID, "question", null, " "))
        .isInstanceOf(AiContextException.class);
    assertThatThrownBy(() -> builder.build(RUN_ID, "question", null, "x".repeat(2001)))
        .isInstanceOf(AiContextException.class);
    assertThatThrownBy(() -> builder.build(RUN_ID, "module", "module:x", null, 10))
        .isInstanceOf(AiContextException.class);
    assertThatThrownBy(() -> builder.build(RUN_ID, "module", "module:x", null, 999999))
        .isInstanceOf(AiContextException.class);
  }

  @Test
  void mapsMissingTargetsToStableNotFoundCodes() {
    AiContextBuilder empty = new AiContextBuilder((runId, kind, targetKey) -> Optional.empty());
    assertThatThrownBy(() -> empty.build(RUN_ID, "module", "module:x", null))
        .isInstanceOf(AiContextException.class)
        .extracting(e -> ((AiContextException) e).code())
        .isEqualTo("MODULE_NOT_FOUND");
    assertThatThrownBy(() -> empty.build(RUN_ID, "flow", "flow:x", null))
        .isInstanceOf(AiContextException.class)
        .extracting(e -> ((AiContextException) e).code())
        .isEqualTo("FLOW_NOT_FOUND");
    assertThatThrownBy(() -> empty.build(RUN_ID, "finding", "PERF-001:x", null))
        .isInstanceOf(AiContextException.class)
        .extracting(e -> ((AiContextException) e).code())
        .isEqualTo("FINDING_NOT_FOUND");
    assertThatThrownBy(() -> empty.build(RUN_ID, "question", null, "pergunta"))
        .isInstanceOf(AiContextException.class)
        .extracting(e -> ((AiContextException) e).code())
        .isEqualTo("RUN_NOT_FOUND");
    AiContextBuilder nullMaterial = new AiContextBuilder((runId, kind, targetKey) -> null);
    assertThatThrownBy(() -> nullMaterial.build(RUN_ID, "module", "module:x", null))
        .isInstanceOf(AiContextException.class);
    assertThatThrownBy(() -> empty.build(RUN_ID, "module", "module:x", null, 10))
        .isInstanceOf(AiContextException.class);
  }

  @Test
  void propagatesUnavailableEvidenceAndMaterialTruncation() {
    AiRunMaterial material =
        new AiRunMaterial(List.of(), List.of(), List.of(), List.of(), List.of(), 2, true);
    AiContext context = builder(material).build(RUN_ID, "question", null, "Pergunta?");
    assertThat(context.manifest().truncated()).isTrue();
    assertThat(context.manifest().omittedEvidence()).isEqualTo(2);
    assertThat(context.gaps())
        .containsExactly("contexto truncado por orçamento ou limites", "2 evidência(s) omitida(s)");
  }

  @Test
  void capsFlowStepsAndEvidenceSnippetSize() {
    List<AiRunMaterial.FlowStepData> steps = new ArrayList<>();
    for (int i = 0; i < 61; i++) {
      steps.add(
          new AiRunMaterial.FlowStepData(
              "s" + i, null, "node:" + i, "type", "Type" + i, null, null, null, null, null, i, 0, true, null));
    }
    AiRunMaterial.FlowData flow =
        new AiRunMaterial.FlowData("flow:x", "node:0", "backend", "2", false, steps);
    List<AiRunMaterial.LineData> lines = new ArrayList<>();
    lines.add(new AiRunMaterial.LineData(1, "x".repeat(5000)));
    for (int i = 2; i <= 50; i++) lines.add(new AiRunMaterial.LineData(i, "line " + i));
    AiRunMaterial.EvidenceData evidence =
        new AiRunMaterial.EvidenceData(
            "ev-long", "src/Long.java", 1, 1, 50, 1, "code", lines);
    AiRunMaterial material =
        new AiRunMaterial(
            List.of(), List.of(), List.of(flow), List.of(), List.of(evidence), 0, false);
    AiContext context = builder(material).build(RUN_ID, "flow", "flow:x", null);
    assertThat(context.flows()).hasSize(1);
    assertThat(context.flows().get(0).steps()).hasSize(60);
    assertThat(context.flows().get(0).truncated()).isTrue();
    assertThat(context.evidence()).hasSize(1);
    assertThat(context.evidence().get(0).truncated()).isTrue();
    assertThat(context.evidence().get(0).lines()).hasSize(1);
    assertThat(context.evidence().get(0).text()).hasSize(4000);
  }

  @Test
  void usesTargetPriorityAndCapsNodesEdgesFindings() {
    List<AiRunMaterial.NodeData> nodes = new ArrayList<>();
    for (int i = 0; i < 45; i++) {
      nodes.add(
          new AiRunMaterial.NodeData(
              "node:" + i, "type", "N" + i, null, null, "direct", null, Map.of(), List.of()));
    }
    nodes.add(
        new AiRunMaterial.NodeData(
            "module:target", "module", "target", null, null, "direct", null, Map.of(), List.of()));
    List<AiRunMaterial.EdgeData> edges = new ArrayList<>();
    for (int i = 0; i < 65; i++) {
      edges.add(
          new AiRunMaterial.EdgeData(
              "edge:" + i, "depends_on", "node:0", "node:1", "", "direct", null, Map.of(), List.of()));
    }
    List<ModelFinding> findings = new ArrayList<>();
    for (int i = 0; i < 25; i++) {
      findings.add(finding("PERF-001:" + i));
    }
    AiRunMaterial material =
        new AiRunMaterial(nodes, edges, List.of(), findings, List.of(), 0, false);
    AiContext context = builder(material).build(RUN_ID, "module", "module:target", null);
    assertThat(context.nodes()).hasSize(AiContextBuilder.MAX_NODES);
    assertThat(context.nodes().get(0).key()).isEqualTo("module:target");
    assertThat(context.edges()).hasSize(AiContextBuilder.MAX_EDGES);
    assertThat(context.findings()).hasSize(AiContextBuilder.MAX_FINDINGS);
    assertThat(context.manifest().truncated()).isTrue();
  }

  private static ModelFinding finding(String key) {
    return new ModelFinding(
        key,
        "PERF-001",
        "1",
        "risk_pattern",
        "high",
        "Título",
        "Resumo",
        new ModelFinding.Anchors(List.of(), List.of(), List.of()),
        List.of("ev-aaa"),
        List.of(),
        List.of("Verificar"),
        new ModelFinding.Recommendation("Ação", "Benefício", List.of()),
        List.of(),
        Map.of());
  }
}
