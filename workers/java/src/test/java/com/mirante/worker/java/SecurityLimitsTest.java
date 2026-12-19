package com.mirante.worker.java;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.worker.java.facts.DiagnosticFact;
import com.mirante.worker.java.facts.FactsArtifact;
import com.mirante.worker.java.facts.NodeFact;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SecurityLimitsTest {

  @TempDir Path tempDir;

  @Test
  void skipsOversizedAndInvalidUtf8FilesAndSymlinksWithDiagnostics() throws IOException {
    Path root = Files.createDirectory(tempDir.resolve("root"));
    writePom(root, "limits-demo");
    Path javaDir = Files.createDirectories(root.resolve("src/main/java/com/example/limits"));
    Files.writeString(javaDir.resolve("Good.java"), "package com.example.limits; public class Good {}\n");

    String large = "package com.example.limits;\npublic class Huge {\n//" + "x".repeat(1_048_600) + "\n}\n";
    Files.writeString(javaDir.resolve("Huge.java"), large);
    Files.write(javaDir.resolve("BadUtf8.java"), new byte[] {(byte) 0xC3, (byte) 0x28, (byte) 0xFF});

    Path outsideDir = Files.createDirectories(tempDir.resolve("outside"));
    Path secret = outsideDir.resolve("Secret.java");
    Files.writeString(secret, "package com.example.outside; public class Secret {}\n");
    Files.createSymbolicLink(javaDir.resolve("Link.java"), secret.toAbsolutePath());

    FactsArtifact artifact = FactsExtractor.extract(root);
    assertThat(SchemaValidator.facts().validate(TestFixtures.json(artifact))).isEmpty();
    List<String> codes = artifact.diagnostics().stream().map(DiagnosticFact::code).toList();
    assertThat(codes)
        .contains(
            "FILE_SYMLINK_IGNORED",
            "JAVA_FILE_TOO_LARGE",
            "JAVA_READ_ERROR");
    assertThat(diagnostics(artifact, "JAVA_FILE_TOO_LARGE"))
        .anySatisfy(
            d -> {
              assertThat(d.path()).endsWith("Huge.java");
              assertThat(d.details()).containsKey("bytes").containsKey("maxBytes");
            });
    assertThat(diagnostics(artifact, "JAVA_READ_ERROR"))
        .anySatisfy(d -> assertThat(d.path()).endsWith("BadUtf8.java"));
    assertThat(diagnostics(artifact, "FILE_SYMLINK_IGNORED"))
        .anySatisfy(d -> assertThat(d.path()).endsWith("Link.java"));

    Map<String, NodeFact> nodes = TestFixtures.nodes(artifact);
    assertThat(nodes).containsKey("type:java:com.example.limits.Good");
    assertThat(nodes.keySet())
        .noneMatch(k -> k.contains("Huge"))
        .noneMatch(k -> k.contains("Secret"))
        .noneMatch(k -> k.contains("BadUtf8"));
    assertThat(nodes).doesNotContainKey("type:java:com.example.limits.Huge");
  }

  @Test
  void skipsOversizedPomAndMigrationAndSymlinkedMigration() throws IOException {
    Path pomRoot = Files.createDirectory(tempDir.resolve("pom-root"));
    String largePom = "<project><artifactId>big</artifactId>" + " ".repeat(1_048_600) + "</project>";
    Files.writeString(pomRoot.resolve("pom.xml"), largePom);
    FactsArtifact pomArtifact = FactsExtractor.extract(pomRoot);
    assertThat(SchemaValidator.facts().validate(TestFixtures.json(pomArtifact))).isEmpty();
    assertThat(diagnostics(pomArtifact, "POM_TOO_LARGE")).hasSize(1);
    assertThat(pomArtifact.nodes()).isEmpty();

    Path migrationRoot = Files.createDirectory(tempDir.resolve("migration-root"));
    writePom(migrationRoot, "migration-demo");
    Path migrations = Files.createDirectories(migrationRoot.resolve("src/main/resources/db/migration"));
    String largeSql = "CREATE TABLE huge_table (id bigint);\n--" + "x".repeat(1_048_600);
    Files.writeString(migrations.resolve("V1__big.sql"), largeSql);
    Path outsideSql = tempDir.resolve("outside/V2__link.sql");
    Files.createDirectories(outsideSql.getParent());
    Files.writeString(outsideSql, "CREATE TABLE linked_table (id bigint);\n");
    Files.createSymbolicLink(migrations.resolve("V2__link.sql"), outsideSql.toAbsolutePath());

    FactsArtifact migrationArtifact = FactsExtractor.extract(migrationRoot);
    assertThat(SchemaValidator.facts().validate(TestFixtures.json(migrationArtifact))).isEmpty();
    assertThat(diagnostics(migrationArtifact, "MIGRATION_FILE_TOO_LARGE"))
        .anySatisfy(d -> assertThat(d.path()).endsWith("V1__big.sql"));
    assertThat(diagnostics(migrationArtifact, "FILE_SYMLINK_IGNORED"))
        .anySatisfy(d -> assertThat(d.path()).endsWith("V2__link.sql"));
    assertThat(TestFixtures.nodes(migrationArtifact).keySet())
        .noneMatch(k -> k.contains("huge_table"))
        .noneMatch(k -> k.contains("linked_table"));

    Path pomLinkRoot = Files.createDirectory(tempDir.resolve("pom-link-root"));
    Path outsidePom = tempDir.resolve("outside/pom.xml");
    Files.writeString(outsidePom, "<project><artifactId>linked</artifactId></project>\n");
    Files.createSymbolicLink(pomLinkRoot.resolve("pom.xml"), outsidePom.toAbsolutePath());
    FactsArtifact pomLinkArtifact = FactsExtractor.extract(pomLinkRoot);
    assertThat(SchemaValidator.facts().validate(TestFixtures.json(pomLinkArtifact))).isEmpty();
    assertThat(diagnostics(pomLinkArtifact, "FILE_SYMLINK_IGNORED"))
        .anySatisfy(d -> assertThat(d.path()).isEqualTo("pom.xml"));
    assertThat(pomLinkArtifact.nodes()).isEmpty();
  }

  @Test
  void masksSqlCommentsStringsAndNormalizesIdentifiers() throws IOException {
    Path root = Files.createDirectory(tempDir.resolve("sql-root"));
    writePom(root, "sql-demo");
    Path migrations = Files.createDirectories(root.resolve("src/main/resources/db/migration"));
    Files.writeString(
        migrations.resolve("V1__objects.sql"),
        """
        CREATE TABLE "QuotedTable" (id bigint);
        CREATE TABLE public.plain_table (id bigint);
        CREATE TABLE UPPER_TABLE (id bigint);
        CREATE UNLOGGED TABLE "QuotedSchema"."Nested" (id bigint);
        /* CREATE TABLE block_fake (id bigint); */
        -- CREATE TABLE line_fake (id bigint);
        INSERT INTO x VALUES ('it''s CREATE TABLE string_fake (id bigint);');
        """);

    FactsArtifact artifact = FactsExtractor.extract(root);
    assertThat(SchemaValidator.facts().validate(TestFixtures.json(artifact))).isEmpty();
    assertThat(TestFixtures.nodes(artifact).keySet())
        .contains(
            "table:postgres:public.QuotedTable",
            "table:postgres:public.plain_table",
            "table:postgres:public.upper_table",
            "table:postgres:QuotedSchema.Nested")
        .noneMatch(k -> k.contains("fake"));
    assertThat(TestFixtures.nodes(artifact).get("table:postgres:public.plain_table").metadata())
        .containsEntry("schema", "public")
        .containsEntry("name", "plain_table")
        .containsEntry("origin", "migration");
  }

  private static void writePom(Path root, String artifactId) throws IOException {
    Files.writeString(
        root.resolve("pom.xml"),
        "<project><modelVersion>4.0.0</modelVersion><groupId>com.example</groupId>"
            + "<artifactId>"
            + artifactId
            + "</artifactId></project>\n",
        StandardCharsets.UTF_8);
  }

  private static List<DiagnosticFact> diagnostics(FactsArtifact artifact, String code) {
    return artifact.diagnostics().stream().filter(d -> d.code().equals(code)).toList();
  }
}
