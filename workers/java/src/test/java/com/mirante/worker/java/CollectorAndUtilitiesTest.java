package com.mirante.worker.java;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.worker.java.extract.TextSafety;
import com.mirante.worker.java.facts.DiagnosticFact;
import com.mirante.worker.java.facts.EdgeFact;
import com.mirante.worker.java.facts.Evidence;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.KeyFactory;
import com.mirante.worker.java.facts.NodeFact;
import com.mirante.worker.java.facts.Span;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class CollectorAndUtilitiesTest {

  @Test
  void keyFactoryIsDeterministicAndDiscriminatorSensitive() {
    assertThat(KeyFactory.moduleKey(null, "app")).isEqualTo("module:maven:_:app");
    assertThat(KeyFactory.moduleKey("com.acme", "app")).isEqualTo("module:maven:com.acme:app");
    assertThat(KeyFactory.typeKey("com.acme.A")).isEqualTo("type:java:com.acme.A");
    assertThat(KeyFactory.functionKey("com.acme.A", "run", "String, int"))
        .isEqualTo("function:java:com.acme.A#run(String, int)");
    assertThat(KeyFactory.endpointKey("GET", "/x")).isEqualTo("endpoint:http:GET:/x");
    assertThat(KeyFactory.tableKey("public", "t")).isEqualTo("table:postgres:public.t");
    assertThat(KeyFactory.unresolvedKey("java", "ambiguous", "X"))
        .startsWith("unresolved:java:ambiguous:")
        .isEqualTo(KeyFactory.unresolvedKey("java", "ambiguous", "X"));
    assertThat(KeyFactory.sha256Hex("abc")).hasSize(64);
    assertThat(KeyFactory.edgeKey("calls", "a", "b", null))
        .isEqualTo(KeyFactory.edgeKey("calls", "a", "b", ""))
        .isNotEqualTo(KeyFactory.edgeKey("calls", "a", "b", "1"));
  }

  @Test
  void factCollectorDeduplicatesMergesAndSorts() {
    FactCollector collector = new FactCollector();
    Evidence late = new Evidence("B.java", 5, 1, 5, 2, "code", null);
    Evidence early = new Evidence("A.java", 2, 1, 2, 2, "code", null);
    Map<String, Object> metadata = new TreeMap<>();
    metadata.put("x", 1);
    NodeFact firstNode =
        new NodeFact("k1", "type", "A", null, "java", null, null, "direct", null, metadata, List.of(late));
    NodeFact secondNode =
        new NodeFact("k1", "type", "A", "com.A", "java", "m", "p", "direct", "high", null, List.of(early));
    collector.addNode(firstNode);
    collector.addNode(secondNode);
    assertThat(collector.node("k1").qualifiedName()).isEqualTo("com.A");
    assertThat(collector.node("k1").moduleKey()).isEqualTo("m");
    assertThat(collector.node("k1").confidence()).isEqualTo("high");
    assertThat(collector.node("k1").metadata()).containsEntry("x", 1);
    assertThat(collector.node("k1").evidence()).extracting(Evidence::path).containsExactly("A.java", "B.java");

    NodeFact root = new NodeFact("k2", "type", "Root", null, "java", null, null, "direct", "high", null, List.of(early));
    collector.addNode(root);
    assertThat(collector.node("k2").confidence()).isEqualTo("high");

    EdgeFact inferred =
        new EdgeFact(
            "e1", "maps_to", "a", "b", "", "inferred", "low", "h", "1", Map.of("via", "x"), List.of(late));
    EdgeFact direct =
        new EdgeFact("e1", "maps_to", "a", "b", "", "direct", "high", null, null, null, List.of(early));
    collector.addEdge(inferred);
    collector.addEdge(direct);
    EdgeFact merged = collector.edges().stream().filter(e -> e.key().equals("e1")).findFirst().orElseThrow();
    assertThat(merged.derivation()).isEqualTo("direct");
    assertThat(merged.confidence()).isEqualTo("high");
    assertThat(merged.evidence()).hasSize(2);

    EdgeFact inferredSecond =
        new EdgeFact(
            "e1", "maps_to", "a", "b", "", "inferred", "low", "h", "1", Map.of("via", "x"), List.of(early));
    collector.addEdge(inferredSecond);
    assertThat(collector.edges().stream().filter(e -> e.key().equals("e1")).findFirst().orElseThrow().derivation())
        .isEqualTo("direct");

    EdgeFact onlyInferred =
        new EdgeFact(
            "e2", "maps_to", "c", "d", "", "inferred", "medium", "h", "1", Map.of("via", "y"), List.of(late));
    collector.addEdge(onlyInferred);
    assertThat(collector.edges().stream().filter(e -> e.key().equals("e2")).findFirst().orElseThrow().derivation())
        .isEqualTo("inferred");

    collector.addDiagnostic(new DiagnosticFact("B_CODE", "warning", "msg", "b.java", null, null, null, null, null));
    collector.addDiagnostic(new DiagnosticFact("A_CODE", "warning", "msg", "a.java", null, null, null, null, null));
    collector.addDiagnostic(new DiagnosticFact("A_CODE", "warning", "msg", "a.java", null, null, null, null, null));
    assertThat(collector.diagnostics())
        .extracting(DiagnosticFact::code)
        .containsExactly("A_CODE", "B_CODE");
  }

  @Test
  void textSafetySanitizesTruncatesAndConvertsCamelCase() {
    assertThat(TextSafety.sanitize(null, 10)).isEmpty();
    assertThat(TextSafety.sanitize("a\nb\tc\u0001d", 10)).isEqualTo("a b c?d");
    assertThat(TextSafety.sanitize("abcdefghij", 5)).isEqualTo("abcde...");
    assertThat(TextSafety.sanitize("abc", 5)).isEqualTo("abc");
    assertThat(TextSafety.camelToSnake("ChatMessage")).isEqualTo("chat_message");
    assertThat(TextSafety.camelToSnake("RadarConfig")).isEqualTo("radar_config");
    assertThat(TextSafety.camelToSnake("HTTPRequest")).isEqualTo("http_request");
    assertThat(TextSafety.camelToSnake("AntiSpamV2")).isEqualTo("anti_spam_v2");
    assertThat(TextSafety.camelToSnake("")).isEmpty();
    assertThat(TextSafety.camelToSnake(null)).isEmpty();
  }

  @Test
  void spanBuildsOneBasedEvidenceAndRelativePaths() {
    assertThat(Span.lineColAt("a\nb", 2)).isEqualTo(new Span.LineCol(2, 1));
    assertThat(Span.lineColAt("a\nb", 99)).isEqualTo(new Span.LineCol(2, 2));
    assertThat(Span.lineColAt("a", -1)).isEqualTo(new Span.LineCol(1, 1));
    Evidence fromOffsets = Span.fromOffsets("A.java", "line1\nline2", 6, 9, "code");
    assertThat(fromOffsets).isEqualTo(new Evidence("A.java", 2, 1, 2, 4, "code", null));
    Evidence atText = Span.atText("A.java", "line1\n@Get\nfoo", "@Get", "code");
    assertThat(atText).isEqualTo(new Evidence("A.java", 2, 1, 2, 4, "code", null));
    Evidence fallback = Span.atText("A.java", "x", "missing", "code");
    assertThat(fallback).isEqualTo(new Evidence("A.java", 1, 1, 1, 1, "code", null));
    assertThat(Span.normalizeRelative(Path.of("/r"), Path.of("/r/src/A.java")))
        .isEqualTo("src/A.java");
  }
}
