package com.mirante.worker.java;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SchemaValidatorTest {

  private final SchemaValidator validator = SchemaValidator.facts();
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void validArtifactPasses() {
    JsonNode valid = TestFixtures.json(TestFixtures.extract("spring-demo"));
    assertThat(validator.validate(valid)).isEmpty();
  }

  @Test
  void catchesMissingRequiredTypeEnumAdditionalPropertyAndConditionalKeywords() {
    JsonNode valid = TestFixtures.json(TestFixtures.extract("spring-demo"));
    ObjectNode root = (ObjectNode) valid.deepCopy();

    ObjectNode missingNodes = root.deepCopy();
    missingNodes.remove("nodes");
    assertThat(validator.validate(missingNodes))
        .anyMatch(error -> error.contains("campo obrigatório ausente nodes"));

    ObjectNode badConst = root.deepCopy();
    badConst.put("factsVersion", "v9");
    assertThat(validator.validate(badConst)).anyMatch(error -> error.contains("const esperado"));

    ObjectNode badType = root.deepCopy();
    badType.put("workerId", 42);
    assertThat(validator.validate(badType)).anyMatch(error -> error.contains("tipo esperado"));

    ObjectNode extraProperty = root.deepCopy();
    ((ObjectNode) extraProperty.withArray("nodes").get(0)).put("surprise", true);
    assertThat(validator.validate(extraProperty))
        .anyMatch(error -> error.contains("propriedade adicional não permitida surprise"));

    ObjectNode badEnum = root.deepCopy();
    ((ObjectNode) badEnum.withArray("nodes").get(0)).put("kind", "bogus");
    assertThat(validator.validate(badEnum)).anyMatch(error -> error.contains("fora do enum"));

    ObjectNode invalidInferred = root.deepCopy();
    ObjectNode inferred = findInferredEdge(invalidInferred);
    inferred.remove("heuristicVersion");
    assertThat(validator.validate(invalidInferred))
        .anyMatch(error -> error.contains("campo obrigatório ausente heuristicVersion"));

    ObjectNode missingEvidence = root.deepCopy();
    ((ObjectNode) missingEvidence.withArray("nodes").get(0)).remove("evidence");
    assertThat(validator.validate(missingEvidence))
        .anyMatch(error -> error.contains("campo obrigatório ausente evidence"));

    ObjectNode badPattern = root.deepCopy();
    ((ObjectNode) badPattern.withArray("diagnostics").addObject())
        .put("code", "bad-code")
        .put("severity", "warning")
        .put("message", "x");
    assertThat(validator.validate(badPattern))
        .anyMatch(error -> error.contains("não casa com pattern"));

    ObjectNode badSeverity = root.deepCopy();
    ((ObjectNode) badSeverity.withArray("diagnostics").addObject())
        .put("code", "GOOD_CODE")
        .put("severity", "fatal")
        .put("message", "x");
    assertThat(validator.validate(badSeverity)).anyMatch(error -> error.contains("fora do enum"));

    List<String> allErrors = validator.validate(badType);
    assertThat(allErrors).isNotEmpty();
  }

  @Test
  void catchesArrayAndNumericBounds() {
    ObjectNode root =
        mapper.createObjectNode();
    root.put("factsVersion", "v0");
    root.put("workerId", "w");
    root.put("workerVersion", "1");
    root.put("language", "java");
    root.putArray("nodes");
    root.putArray("edges");
    root.putArray("httpCalls");
    root.putArray("diagnostics");
    assertThat(validator.validate(root)).isEmpty();

    ObjectNode emptyRun = root.deepCopy();
    ((ObjectNode) emptyRun.withArray("nodes").addObject())
        .put("key", "k")
        .put("kind", "type")
        .put("name", "N")
        .put("derivation", "direct")
        .putArray("evidence")
        .addObject()
        .put("path", "A.java")
        .put("startLine", 0)
        .put("startCol", 1)
        .put("endLine", 1)
        .put("endCol", 1)
        .put("sourceType", "code");
    assertThat(validator.validate(emptyRun)).anyMatch(error -> error.contains("minimum"));
    assertThat(validator.validate(mapper.createObjectNode())).isNotEmpty();
  }

  private static ObjectNode findInferredEdge(ObjectNode root) {
    for (JsonNode edge : root.withArray("edges")) {
      if ("inferred".equals(edge.path("derivation").asText())) {
        return (ObjectNode) edge;
      }
    }
    throw new AssertionError("fixture sem aresta inferred");
  }
}
