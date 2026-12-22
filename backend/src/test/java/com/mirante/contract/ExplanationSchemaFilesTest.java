package com.mirante.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.ai.AiContext;
import com.mirante.ai.AiContextBuilder;
import com.mirante.ai.AiRunMaterial;
import com.mirante.ai.Explanation;
import com.mirante.ai.ExplanationValidator;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Sanidade do contrato executável de Explanation v0 e rejeição de estados inválidos. */
class ExplanationSchemaFilesTest {

  private static final Path SCHEMA_FILE =
      Path.of("..", "contracts", "schemas", "ai", "v0", "explanation.schema.json");
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void schemaIsValidJsonWithExpectedContractSections() throws Exception {
    assertThat(SCHEMA_FILE).exists();
    JsonNode schema = MAPPER.readTree(Files.readString(SCHEMA_FILE));
    assertThat(schema.path("$schema").asString())
        .isEqualTo("https://json-schema.org/draft/2020-12/schema");
    assertThat(schema.path("properties").path("schemaVersion").path("const").asString())
        .isEqualTo("v0");
    JsonNode defs = schema.path("$defs");
    for (String section : new String[] {"Claim", "Citation", "Model", "ContextManifest"}) {
      assertThat(defs.has(section)).as("$defs.%s", section).isTrue();
    }
    assertThat(schema.path("properties").path("kind").path("enum").toString())
        .contains("module", "flow", "finding", "question");
    assertThat(schema.path("properties").path("status").path("enum").toString())
        .contains("answered", "insufficient_evidence");
  }

  @Test
  void validatesAProducedExplanationAndRejectsInvalidVariant() throws Exception {
    String validJson = MAPPER.writeValueAsString(sampleExplanation());
    assertThat(SchemaCheck.explanation().validate(MAPPER.readTree(validJson))).isEmpty();

    assertThat(
            SchemaCheck.explanation()
                .validate(MAPPER.readTree(validJson.replace("\"kind\":\"module\"", "\"kind\":\"question\""))))
        .isNotEmpty();
    assertThat(
            SchemaCheck.explanation()
                .validate(
                    MAPPER.readTree(
                        validJson.replace("\"targetKey\":\"module:maven:com.example:demo\"", "\"targetKey\":null"))))
        .isNotEmpty();
    assertThat(
            SchemaCheck.explanation()
                .validate(
                    MAPPER.readTree(
                        validJson
                            .replace("\"status\":\"answered\"", "\"status\":\"insufficient_evidence\"")
                            .replace("\"fallback\":null", "\"fallback\":\"não há evidência na análise\""))))
        .isNotEmpty();
    assertThat(
            SchemaCheck.explanation()
                .validate(
                    MAPPER.readTree(
                        validJson.replace(
                            "\"schemaVersion\":\"v0\"", "\"schemaVersion\":\"v0\",\"extra\":true"))))
        .isNotEmpty();
    assertThat(
            SchemaCheck.explanation()
                .validate(
                    MAPPER.readTree(
                        validJson.replace(
                            "\"fallback\":null", "\"fallback\":\"não há evidência na análise\""))))
        .isNotEmpty();
  }

  private static Explanation sampleExplanation() throws Exception {
    AiRunMaterial material =
        MAPPER.readValue(
            Files.readString(Path.of("src/test/resources/fixtures/ai/context-material.json")),
            AiRunMaterial.class);
    AiContextBuilder builder = new AiContextBuilder((runId, kind, targetKey) -> Optional.of(material));
    AiContext context =
        builder.build(
            UUID.fromString("11111111-1111-1111-1111-111111111111"),
            "module",
            "module:maven:com.example:demo",
            null);
    JsonNode raw =
        MAPPER.readTree(
            Files.readString(Path.of("src/test/resources/fixtures/ai/raw-response-valid.json")));
    return new ExplanationValidator()
        .validate(context, new Explanation.ModelInfo("test-provider", "test-model"), "v1", raw);
  }
}
