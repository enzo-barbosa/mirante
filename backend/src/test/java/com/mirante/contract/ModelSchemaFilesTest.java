package com.mirante.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Sanidade do contrato executável: o JSON Schema v0 existe, é JSON válido e tem as seções do contrato. */
class ModelSchemaFilesTest {

  private static final Path SCHEMA_DIR = Path.of("..", "contracts", "schemas", "model", "v0");

  @Test
  void modelSchemaIsValidJsonWithExpectedContractSections() throws Exception {
    Path schemaFile = SCHEMA_DIR.resolve("model.schema.json");
    assertThat(schemaFile).exists();

    JsonNode schema = new ObjectMapper().readTree(Files.readString(schemaFile));

    assertThat(schema.path("$schema").asString())
        .isEqualTo("https://json-schema.org/draft/2020-12/schema");
    assertThat(schema.path("properties").path("modelVersion").path("const").asString())
        .isEqualTo("v0");

    JsonNode defs = schema.path("$defs");
    for (String section :
        new String[] {"Node", "Edge", "Flow", "FlowStep", "Finding", "Evidence", "Diagnostic", "Coverage"}) {
      assertThat(defs.has(section)).as("$defs.%s", section).isTrue();
    }

    assertThat(defs.path("NodeKind").path("enum").toString())
        .contains("module", "type", "function", "ui_component", "endpoint", "table",
            "external_service", "unresolved");
    assertThat(defs.path("EdgeKind").path("enum").toString())
        .contains("depends_on", "calls", "http_calls", "reads", "writes", "renders");
  }
}
