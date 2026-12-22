package com.mirante.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.contract.SchemaCheck;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Golden determinístico do contrato Explanation v0 sobre fixture sintético. */
class AiFixtureGoldenTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void producesGoldenExplanationAndContextManifestDeterministically() throws Exception {
    AiRunMaterial material =
        MAPPER.readValue(
            Files.readString(Path.of("src/test/resources/fixtures/ai/context-material.json")),
            AiRunMaterial.class);
    AiContextBuilder builder = new AiContextBuilder((runId, kind, targetKey) -> Optional.of(material));
    UUID runId = UUID.fromString("11111111-1111-1111-1111-111111111111");
    AiContext context =
        builder.build(runId, "module", "module:maven:com.example:demo", null);
    JsonNode raw =
        MAPPER.readTree(
            Files.readString(Path.of("src/test/resources/fixtures/ai/raw-response-valid.json")));
    Explanation explanation =
        new ExplanationValidator()
            .validate(
                context,
                new Explanation.ModelInfo("test-provider", "test-model"),
                "v1",
                raw);
    JsonNode golden =
        MAPPER.readTree(
            Files.readString(Path.of("src/test/resources/fixtures/golden/explanation-v0.json")));
    JsonNode actual = MAPPER.readTree(MAPPER.writeValueAsString(explanation));

    assertThat(actual).isEqualTo(golden);
    assertThat(SchemaCheck.explanation().validate(actual)).isEmpty();
    assertThat(context.manifest().estimatedTokens()).isEqualTo(485);
    assertThat(MAPPER.writeValueAsString(builder.build(runId, "module", "module:maven:com.example:demo", null)))
        .isEqualTo(MAPPER.writeValueAsString(context));
  }
}
