package com.mirante.worker.java;

import com.mirante.worker.java.extract.ConfigAllowlistReader;
import com.mirante.worker.java.extract.MigrationTableReader;
import com.mirante.worker.java.extract.ModuleReader;
import com.mirante.worker.java.extract.StructuralAnalyzer;
import com.mirante.worker.java.facts.CoverageFact;
import com.mirante.worker.java.facts.CoverageTracker;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.FactsArtifact;
import com.mirante.worker.java.facts.NodeFact;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Orquestra a extração source-only e monta o artefato facts v0. */
public final class FactsExtractor {

  private FactsExtractor() {}

  public static FactsArtifact extract(Path root) {
    Path normalized = root.toAbsolutePath().normalize();
    FactCollector collector = new FactCollector();
    CoverageTracker tracker = new CoverageTracker();
    Optional<NodeFact> module = ModuleReader.read(normalized, collector);
    String moduleKey = module.map(NodeFact::key).orElse(null);
    List<MigrationTableReader.TableRef> tables =
        MigrationTableReader.read(normalized, moduleKey, collector);
    ConfigAllowlistReader.ConfigSnapshot configSnapshot =
        ConfigAllowlistReader.readSnapshot(normalized, collector);
    for (com.mirante.worker.java.facts.RuleFacts.ConfigFact fact : configSnapshot.ruleConfig()) {
      collector.addRuleConfig(fact);
    }
    StructuralAnalyzer.analyze(
        normalized, moduleKey, tables, collector, configSnapshot.baseUrls(), tracker);
    return new FactsArtifact(
        FactCollector.FACTS_VERSION,
        FactCollector.WORKER_ID,
        FactCollector.WORKER_VERSION,
        "java",
        collector.nodes(),
        collector.edges(),
        List.of(),
        collector.diagnostics(),
        new CoverageFact(tracker.metrics()),
        collector.ruleFacts());
  }
}
