package com.mirante.worker.java.extract;

import com.mirante.worker.java.facts.Evidence;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.NodeFact;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Cria (ou reusa por chave) o nó {@code unresolved} para alvos de tipo não resolvidos. */
final class UnresolvedSupport {

  private UnresolvedSupport() {}

  static void ensure(
      TypeIndex.TypeInfo owner,
      TypeIndex.Unresolved unresolved,
      Evidence evidence,
      FactCollector collector) {
    Map<String, Object> metadata = new TreeMap<>();
    metadata.put("reason", unresolved.reason());
    metadata.put("hint", unresolved.hint());
    metadata.put("expectedKind", "type");
    collector.addNode(
        new NodeFact(
            unresolved.key(),
            "unresolved",
            unresolved.name(),
            unresolved.qualifiedName(),
            "java",
            owner.moduleKey(),
            null,
            "direct",
            null,
            metadata,
            List.of(evidence)));
  }
}
