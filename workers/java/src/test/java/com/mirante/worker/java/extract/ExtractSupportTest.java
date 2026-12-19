package com.mirante.worker.java.extract;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExtractSupportTest {

  @Test
  void normalizesEndpointPaths() {
    assertThat(EndpointExtractor.normalizePath("", "")).isEqualTo("/");
    assertThat(EndpointExtractor.normalizePath("/api", "/x")).isEqualTo("/api/x");
    assertThat(EndpointExtractor.normalizePath("/api/", "/x/")).isEqualTo("/api/x");
    assertThat(EndpointExtractor.normalizePath("api", "//x//y/")).isEqualTo("/api/x/y");
    assertThat(EndpointExtractor.normalizePath("/api", "")).isEqualTo("/api");
    assertThat(EndpointExtractor.normalizePath("", "/x")).isEqualTo("/x");
    assertThat(EndpointExtractor.normalizePath("/api", "/{id}/messages")).isEqualTo("/api/{id}/messages");
    assertThat(EndpointExtractor.normalizePath("/", "/")).isEqualTo("/");
  }

  @Test
  void masksSqlCommentsAndStringsPreservingOffsets() {
    String sql =
        "CREATE TABLE ok (id bigint);\n"
            + "-- CREATE TABLE line_fake (id bigint);\n"
            + "/* CREATE TABLE block_fake (id bigint);\n"
            + "still comment CREATE TABLE block_fake2 */\n"
            + "INSERT INTO x VALUES ('it''s CREATE TABLE string_fake');\n"
            + "CREATE TABLE after (id bigint);\n";
    String masked = MigrationTableReader.maskCommentsAndStrings(sql);
    assertThat(masked).hasSameSizeAs(sql);
    assertThat(masked).contains("CREATE TABLE ok");
    assertThat(masked).contains("CREATE TABLE after");
    assertThat(masked).doesNotContain("line_fake").doesNotContain("block_fake").doesNotContain("string_fake");
    assertThat(masked.chars().filter(c -> c == '\n').count())
        .isEqualTo(sql.chars().filter(c -> c == '\n').count());
  }

  @Test
  void annotationSupportReadsLiteralsHintsAndQualifiedNames() {
    CompilationUnit cu =
        StaticJavaParser.parse(
            """
            import jakarta.persistence.Entity;
            @jakarta.persistence.Entity
            @RequestMapping(value = {"/a", CONST}, path = "/b")
            class Sample {
              @GetMapping("/x")
              void get() {}
            }
            """);
    ClassOrInterfaceDeclaration declaration = cu.getClassByName("Sample").orElseThrow();
    List<AnnotationExpr> annotations = declaration.getAnnotations();
    assertThat(AnnotationSupport.has(annotations, "Entity")).isTrue();
    assertThat(AnnotationSupport.find(annotations, "Entity")).isPresent();
    AnnotationExpr requestMapping = AnnotationSupport.find(annotations, "RequestMapping").orElseThrow();
    assertThat(AnnotationSupport.simpleName(requestMapping)).isEqualTo("RequestMapping");
    assertThat(AnnotationSupport.has(annotations, "Missing")).isFalse();

    AnnotationSupport.LiteralStrings literals =
        AnnotationSupport.literalStrings(requestMapping, "value", "path");
    assertThat(literals.values()).containsExactly("/a", "/b");
    assertThat(literals.unresolvedHints()).containsExactly("CONST");
    assertThat(literals.expressionCount()).isEqualTo(3);
    assertThat(AnnotationSupport.stringValues(requestMapping, "value").unresolved()).isTrue();

    AnnotationExpr getMapping =
        declaration.getMethodsByName("get").get(0).getAnnotations().get(0);
    AnnotationSupport.LiteralStrings single =
        AnnotationSupport.literalStrings(getMapping, "value", "path");
    assertThat(single.values()).containsExactly("/x");
    assertThat(single.unresolvedHints()).isEmpty();
    assertThat(single.expressionCount()).isEqualTo(1);

    AnnotationExpr entity = AnnotationSupport.find(annotations, "Entity").orElseThrow();
    assertThat(AnnotationSupport.simpleName(entity)).isEqualTo("Entity");
  }

  @Test
  void camelToSnakeCoversAcronymAndDigitEdges() {
    assertThat(TextSafety.camelToSnake("URLParser")).isEqualTo("url_parser");
    assertThat(TextSafety.camelToSnake("A")).isEqualTo("a");
  }
}
