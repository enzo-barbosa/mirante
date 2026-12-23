package com.mirante.worker.java;

import com.mirante.worker.java.extract.ConfigAllowlistReader;
import com.mirante.worker.java.extract.MigrationTableReader;
import com.mirante.worker.java.extract.ModuleReader;
import com.mirante.worker.java.extract.StructuralAnalyzer;
import com.mirante.worker.java.facts.CoverageFact;
import com.mirante.worker.java.facts.CoverageTracker;
import com.mirante.worker.java.facts.FactCollector;
import com.mirante.worker.java.facts.FactsArtifact;
import com.mirante.worker.java.facts.RuleFacts;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Orquestra a extração source-only e monta o artefato facts v0 (um ou vários módulos/workspaces). */
public final class FactsExtractor {

  private FactsExtractor() {}

  public static FactsArtifact extract(Path root) {
    Path normalized = root.toAbsolutePath().normalize();
    FactCollector collector = new FactCollector();
    CoverageTracker tracker = new CoverageTracker();
    List<ModuleReader.MavenModule> modules = ModuleReader.discover(normalized, collector);
    List<MigrationTableReader.TableRef> tables = new ArrayList<>();
    Map<String, ConfigAllowlistReader.ConfigValue> config = new TreeMap<>();
    Map<String, RuleFacts.ConfigFact> ruleConfig = new TreeMap<>();
    List<StructuralAnalyzer.SourceModule> sources = new ArrayList<>();
    if (modules.isEmpty()) {
      tables.addAll(MigrationTableReader.read(normalized, normalized, null, collector));
      ConfigAllowlistReader.ConfigSnapshot configSnapshot =
          ConfigAllowlistReader.readSnapshot(normalized, normalized, collector);
      config.putAll(configSnapshot.baseUrls());
      for (RuleFacts.ConfigFact fact : configSnapshot.ruleConfig()) {
        ruleConfig.putIfAbsent(fact.key(), fact);
      }
      sources.add(
          new StructuralAnalyzer.SourceModule(
              null, normalized, normalized.resolve("src/main/java"), false));
    } else {
      for (ModuleReader.MavenModule module : modules) {
        tables.addAll(
            MigrationTableReader.read(
                normalized, module.root(), module.key(), collector));
        ConfigAllowlistReader.ConfigSnapshot configSnapshot =
            ConfigAllowlistReader.readSnapshot(normalized, module.root(), collector);
        configSnapshot.baseUrls().forEach(config::putIfAbsent);
        for (RuleFacts.ConfigFact fact : configSnapshot.ruleConfig()) {
          ruleConfig.putIfAbsent(fact.key(), fact);
        }
        sources.add(
            new StructuralAnalyzer.SourceModule(
                module.key(),
                module.root(),
                module.root().resolve("src/main/java"),
                module.packagingPom()));
      }
    }
    for (RuleFacts.ConfigFact fact : ruleConfig.values()) {
      collector.addRuleConfig(fact);
    }
    StructuralAnalyzer.analyze(
        normalized, sources, tables, collector, config, tracker);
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
