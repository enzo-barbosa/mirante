package com.mirante.worker.java.extract;

import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.mirante.worker.java.facts.DiagnosticFact;
import com.mirante.worker.java.facts.EdgeFact;
import com.mirante.worker.java.facts.Evidence;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.KeyFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Mapeia tipos @Entity para tabelas das migrations via @Table ou heurística de nomenclatura. */
final class EntityMappingExtractor {

  static final String NAMING_HEURISTIC_ID = "spring-naming-to-table";
  static final String NAMING_HEURISTIC_VERSION = "1";

  private EntityMappingExtractor() {}

  static java.util.Optional<String> extract(
      TypeIndex.TypeInfo type, Set<String> tableKeys, FactCollector collector) {
    TypeDeclaration<?> declaration = type.declaration();
    Optional<AnnotationExpr> tableAnnotation =
        AnnotationSupport.find(declaration.getAnnotations(), "Table");
    AnnotationExpr table = tableAnnotation.orElse(null);

    String schema = "public";
    if (table != null) {
      AnnotationSupport.LiteralStrings schemaLiteral =
          AnnotationSupport.literalStrings(table, "schema");
      if (!schemaLiteral.unresolvedHints().isEmpty()) {
        emitUnresolved(type, table, "schema", schemaLiteral.unresolvedHints(), collector);
        return java.util.Optional.empty();
      }
      if (!schemaLiteral.values().isEmpty() && !schemaLiteral.values().get(0).isBlank()) {
        schema = schemaLiteral.values().get(0);
      }
    }

    String explicitName = null;
    if (table != null) {
      AnnotationSupport.LiteralStrings nameLiteral =
          AnnotationSupport.literalStrings(table, "name");
      if (!nameLiteral.unresolvedHints().isEmpty()) {
        emitUnresolved(type, table, "name", nameLiteral.unresolvedHints(), collector);
        return java.util.Optional.empty();
      }
      if (!nameLiteral.values().isEmpty() && !nameLiteral.values().get(0).isBlank()) {
        explicitName = nameLiteral.values().get(0);
      }
    }

    if (explicitName != null) {
      String tableKey = KeyFactory.tableKey(schema, explicitName);
      if (tableKeys.contains(tableKey)) {
        Map<String, Object> attributes = new TreeMap<>();
        attributes.put("via", "table_annotation");
        emitMapping(
            type,
            tableKey,
            "direct",
            null,
            null,
            null,
            attributes,
            List.of(SourceEvidence.at(type.relativePath(), table)),
            collector);
        return java.util.Optional.of(tableKey);
      }
      emitNotFound(type, table, schema, explicitName, "table_annotation", collector);
      return java.util.Optional.empty();
    }

    String derivedName = TextSafety.camelToSnake(type.simpleName());
    String tableKey = KeyFactory.tableKey(schema, derivedName);
    if (tableKeys.contains(tableKey)) {
      List<Evidence> evidence = new ArrayList<>();
      evidence.add(SourceEvidence.at(type.relativePath(), declaration.getName()));
      if (table != null) evidence.add(SourceEvidence.at(type.relativePath(), table));
      Map<String, Object> attributes = new TreeMap<>();
      attributes.put("via", "naming_strategy");
      emitMapping(
          type,
          tableKey,
          "inferred",
          "medium",
          NAMING_HEURISTIC_ID,
          NAMING_HEURISTIC_VERSION,
          attributes,
          evidence,
          collector);
      return java.util.Optional.of(tableKey);
    }
    emitNotFound(
        type,
        table != null ? table : declaration.getName(),
        schema,
        derivedName,
        "naming_strategy",
        collector);
    return java.util.Optional.empty();
  }

  private static void emitMapping(
      TypeIndex.TypeInfo type,
      String tableKey,
      String derivation,
      String confidence,
      String heuristicId,
      String heuristicVersion,
      Map<String, Object> attributes,
      List<Evidence> evidence,
      FactCollector collector) {
    String typeKey = KeyFactory.typeKey(type.fqn());
    String edgeKey = KeyFactory.edgeKey("maps_to", typeKey, tableKey, "");
    collector.addEdge(
        new EdgeFact(
            edgeKey,
            "maps_to",
            typeKey,
            tableKey,
            "",
            derivation,
            confidence,
            heuristicId,
            heuristicVersion,
            attributes,
            evidence));
  }

  private static void emitUnresolved(
      TypeIndex.TypeInfo type,
      AnnotationExpr table,
      String attribute,
      List<String> hints,
      FactCollector collector) {
    Map<String, Object> details = new TreeMap<>();
    details.put("attribute", attribute);
    details.put("entity", type.fqn());
    details.put("hints", hints);
    collector.addDiagnostic(
        SourceEvidence.diagnostic(
            "ENTITY_TABLE_UNRESOLVED",
            "warning",
            "Atributo não literal em @Table; entidade não é vinculada a tabela",
            type.relativePath(),
            table,
            details));
  }

  private static void emitNotFound(
      TypeIndex.TypeInfo type,
      com.github.javaparser.ast.Node location,
      String schema,
      String tableName,
      String via,
      FactCollector collector) {
    Map<String, Object> details = new TreeMap<>();
    details.put("entity", type.fqn());
    details.put("schema", schema);
    details.put("table", tableName);
    details.put("via", via);
    DiagnosticFact diagnostic =
        SourceEvidence.diagnostic(
            "ENTITY_TABLE_NOT_FOUND",
            "warning",
            "Tabela da entidade não encontrada nas migrations; relação maps_to não emitida",
            type.relativePath(),
            location,
            details);
    collector.addDiagnostic(diagnostic);
  }
}
