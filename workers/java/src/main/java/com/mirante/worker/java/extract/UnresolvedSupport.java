package com.mirante.worker.java.extract;

import com.mirante.worker.java.facts.Evidence;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.NodeFact;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Cria (ou reusa por chave) o nó {@code unresolved} para alvos não resolvidos. */
final class UnresolvedSupport {

  private UnresolvedSupport() {}

  static void ensure(
      TypeIndex.TypeInfo owner,
      TypeIndex.Unresolved unresolved,
      Evidence evidence,
      FactCollector collector) {
    ensure(
        owner,
        unresolved.key(),
        unresolved.name(),
        unresolved.qualifiedName(),
        unresolved.reason(),
        unresolved.hint(),
        "type",
        evidence,
        collector);
  }

  static void ensure(
      TypeIndex.TypeInfo owner,
      String key,
      String name,
      String qualifiedName,
      String reason,
      String hint,
      String expectedKind,
      Evidence evidence,
      FactCollector collector) {
    Map<String, Object> metadata = new TreeMap<>();
    metadata.put("reason", reason);
    metadata.put("hint", hint);
    metadata.put("expectedKind", expectedKind);
    collector.addNode(
        new NodeFact(
            key,
            "unresolved",
            name,
            qualifiedName,
            "java",
            owner.moduleKey(),
            null,
            "direct",
            null,
            metadata,
            List.of(evidence)));
  }
}
