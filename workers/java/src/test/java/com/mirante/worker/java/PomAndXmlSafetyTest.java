package com.mirante.worker.java;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.worker.java.facts.DiagnosticFact;
import com.mirante.worker.java.facts.FactsArtifact;
import com.mirante.worker.java.facts.NodeFact;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PomAndXmlSafetyTest {

  @Test
  void missingPomEmitsDiagnosticAndKeepsJavaFactsWithoutModule() {
    FactsArtifact artifact = TestFixtures.extract("pom-missing");
    assertThat(SchemaValidator.facts().validate(TestFixtures.json(artifact))).isEmpty();
    assertThat(artifact.diagnostics())
        .extracting(DiagnosticFact::code)
        .containsExactly("POM_NOT_FOUND");
    Map<String, NodeFact> nodes = TestFixtures.nodes(artifact);
    assertThat(nodes).doesNotContainKey("module:maven:_:pom-missing");
    NodeFact app = nodes.get("type:java:com.example.nopom.App");
    assertThat(app).isNotNull();
    assertThat(app.moduleKey()).isNull();
    assertThat(nodes).containsKey("function:java:com.example.nopom.App#run()");
  }

  @Test
  void doctypeAndExternalEntityInPomAreRejectedWithoutLeakingFileContent() {
    FactsArtifact artifact = TestFixtures.extract("pom-invalid-xxe");
    assertThat(SchemaValidator.facts().validate(TestFixtures.json(artifact))).isEmpty();
    assertThat(artifact.diagnostics())
        .extracting(DiagnosticFact::code)
        .containsExactly("POM_INVALID");
    String json = FactsJson.toJson(artifact);
    assertThat(json).doesNotContain("root:x").doesNotContain("/etc/passwd");
    Map<String, NodeFact> nodes = TestFixtures.nodes(artifact);
    assertThat(nodes.keySet()).noneMatch(k -> k.startsWith("module:maven:"));
    assertThat(nodes.get("type:java:com.example.xxe.App")).isNotNull();
    assertThat(nodes.get("type:java:com.example.xxe.App").moduleKey()).isNull();
  }

  @Test
  void malformedPomAndMissingSourceRootBecomeDiagnostics() {
    FactsArtifact artifact = TestFixtures.extract("pom-malformed");
    assertThat(SchemaValidator.facts().validate(TestFixtures.json(artifact))).isEmpty();
    assertThat(artifact.diagnostics())
        .extracting(DiagnosticFact::code)
        .containsExactly("JAVA_SOURCE_ROOT_NOT_FOUND", "POM_INVALID");
    assertThat(artifact.nodes()).isEmpty();
    assertThat(artifact.edges()).isEmpty();
  }
}
