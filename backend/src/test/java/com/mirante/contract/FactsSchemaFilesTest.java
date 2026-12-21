package com.mirante.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Sanidade do contrato de fatos v0 (spike F1): JSON válido e seções mínimas do contrato. */
class FactsSchemaFilesTest {

  private static final Path SCHEMA_FILE =
      Path.of("..", "contracts", "schemas", "facts", "v0", "facts.schema.json");

  @Test
  void factsSchemaIsValidJsonWithExpectedSections() throws Exception {
    assertThat(SCHEMA_FILE).exists();
    JsonNode schema = new ObjectMapper().readTree(Files.readString(SCHEMA_FILE));

    assertThat(schema.path("$schema").asString())
        .isEqualTo("https://json-schema.org/draft/2020-12/schema");
    assertThat(schema.path("properties").path("factsVersion").path("const").asString())
        .isEqualTo("v0");
    assertThat(schema.path("required").toString())
        .contains("workerId", "language", "nodes", "edges", "httpCalls", "diagnostics");

    JsonNode defs = schema.path("$defs");
    for (String section :
        new String[] {"NodeFact", "EdgeFact", "HttpCallFact", "Evidence", "Diagnostic", "Coverage"}) {
      assertThat(defs.has(section)).as("$defs.%s", section).isTrue();
    }
    assertThat(schema.path("properties").has("coverage")).isTrue();
    assertThat(schema.path("properties").path("coverage").path("$ref").asString())
        .isEqualTo("#/$defs/Coverage");
    assertThat(defs.path("NodeKind").path("enum").toString()).contains("unresolved", "ui_component");
    assertThat(defs.path("EdgeKind").path("enum").toString())
        .contains("calls", "reads", "renders")
        .doesNotContain("http_calls");
    assertThat(schema.path("properties").has("ruleFacts")).isTrue();
    assertThat(schema.path("properties").path("ruleFacts").path("$ref").asString())
        .isEqualTo("#/$defs/RuleFacts");
    for (String section :
        new String[] {
          "RuleFacts",
          "RuleFunctionFact",
          "RuleLoopFact",
          "RuleCallSiteFact",
          "RuleAssociationFact",
          "RuleAssociationAccessFact",
          "RuleRepositoryQueryFact",
          "RuleConfigFact"
        }) {
      assertThat(defs.has(section)).as("$defs.%s", section).isTrue();
    }
    assertThat(defs.path("RuleLoopFact").path("properties").path("kind").path("enum").toString())
        .contains("for", "foreach", "while", "do", "stream", "foreach_call");
    assertThat(defs.path("RuleConfigFact").path("properties").path("key").path("enum").toString())
        .contains("spring.jpa.open-in-view");
  }
}
