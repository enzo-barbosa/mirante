package com.mirante.rules;

import com.mirante.correlation.FactsArtifact;
import com.mirante.model.ModelArtifact;
import com.mirante.model.ModelCoverage;
import com.mirante.model.ModelDiagnostic;
import com.mirante.model.ModelEvidence;
import com.mirante.model.ModelFinding;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Motor determinístico de regras: exceção isolada por regra, low descartado e saída ordenada. */
@Service
public class RuleEngine {

  public static final String PRODUCER_ID = "rule-engine";
  public static final String ENGINE_VERSION = "1";
  public static final Set<String> CATEGORIES =
      Set.of("structural_fact", "risk_pattern", "opportunity", "hypothesis");
  public static final Set<String> CONFIDENCES = Set.of("high", "medium", "low");

  private final List<Rule> rules;

  @Autowired
  public RuleEngine() {
    this(RuleRegistry.rules());
  }

  public RuleEngine(List<Rule> rules) {
    this.rules =
        rules == null
            ? List.of()
            : rules.stream()
                .sorted(Comparator.comparing(rule -> rule.metadata().id()))
                .toList();
  }

  public RuleResult apply(ModelArtifact model, List<FactsArtifact> factsList) {
    if (model == null) throw new IllegalStateException("modelo ausente para regras");
    RuleContext context = new RuleContext(model, factsList);
    List<ModelFinding> findings = new ArrayList<>();
    List<ModelDiagnostic> diagnostics = new ArrayList<>(model.diagnostics());
    Map<String, Integer> metrics = new TreeMap<>();
    if (model.coverage() != null && model.coverage().metrics() != null) {
      metrics.putAll(model.coverage().metrics());
    }
    Map<String, Integer> ruleFindings = new TreeMap<>();
    int evaluated = 0;
    int errors = 0;
    int skippedTotal = 0;
    Set<String> evidenceIds = new HashSet<>();
    for (ModelEvidence evidence : model.evidence()) evidenceIds.add(evidence.id());

    for (Rule rule : rules) {
      RuleMetadata metadata = rule.metadata();
      evaluated++;
      ruleFindings.putIfAbsent(metadata.id(), 0);
      try {
        RuleOutcome outcome = rule.evaluate(context);
        if (outcome == null) throw new IllegalStateException("saída nula");
        List<ModelFinding> accepted = new ArrayList<>();
        int skippedLow = 0;
        for (ModelFinding finding : outcome.findings()) {
          validateFinding(metadata, finding, context, evidenceIds);
          if ("low".equals(finding.confidence())) {
            skippedLow++;
          } else {
            accepted.add(finding);
          }
        }
        if (skippedLow > 0) {
          skippedTotal += skippedLow;
          metrics.merge("rules.skipped_low_confidence." + metadata.id(), skippedLow, Integer::sum);
          Map<String, Object> details = new TreeMap<>();
          details.put("ruleId", metadata.id());
          details.put("skipped", skippedLow);
          diagnostics.add(
              new ModelDiagnostic(
                  "RULE_LOW_CONFIDENCE",
                  "warning",
                  "Regra " + metadata.id() + " descartou " + skippedLow
                      + " candidato(s) de confiança baixa",
                  PRODUCER_ID,
                  ENGINE_VERSION,
                  null,
                  null,
                  null,
                  null,
                  null,
                  details));
        }
        findings.addAll(accepted);
        ruleFindings.merge(metadata.id(), accepted.size(), Integer::sum);
      } catch (RuntimeException e) {
        errors++;
        metrics.merge("rules.errors." + metadata.id(), 1, Integer::sum);
        Map<String, Object> details = new TreeMap<>();
        details.put("ruleId", metadata.id());
        details.put("errorType", e.getClass().getSimpleName());
        diagnostics.add(
            new ModelDiagnostic(
                "RULE_ERROR",
                "warning",
                "Falha ao executar regra " + metadata.id(),
                PRODUCER_ID,
                ENGINE_VERSION,
                null,
                null,
                null,
                null,
                null,
                details));
      }
    }

    findings.sort(
        Comparator.comparing(ModelFinding::ruleId)
            .thenComparing(ModelFinding::key)
            .thenComparing(ModelFinding::confidence));
    Map<String, ModelFinding> unique = new LinkedHashMap<>();
    for (ModelFinding finding : findings) unique.putIfAbsent(finding.key(), finding);
    findings = new ArrayList<>(unique.values());

    diagnostics.sort(
        Comparator.comparing(ModelDiagnostic::code)
            .thenComparing(d -> d.path() == null ? "" : d.path())
            .thenComparing(d -> d.startLine() == null ? 0 : d.startLine())
            .thenComparing(ModelDiagnostic::message)
            .thenComparing(ModelDiagnostic::producerId));

    metrics.put("model.findings", findings.size());
    metrics.put("model.diagnostics", diagnostics.size());
    metrics.put("rules.evaluated", evaluated);
    metrics.put("rules.errors", errors);
    metrics.put("rules.skipped_low_confidence", skippedTotal);
    for (Map.Entry<String, Integer> entry : ruleFindings.entrySet()) {
      metrics.put("rules.findings." + entry.getKey(), entry.getValue());
    }
    ModelArtifact updated =
        new ModelArtifact(
            model.modelVersion(),
            model.nodes(),
            model.edges(),
            model.flows(),
            List.copyOf(findings),
            model.evidence(),
            List.copyOf(diagnostics),
            new ModelCoverage(new TreeMap<>(metrics)));
    return new RuleResult(updated, RuleRegistry.rulesetVersion(rules));
  }

  private static void validateFinding(
      RuleMetadata metadata,
      ModelFinding finding,
      RuleContext context,
      Set<String> modelEvidenceIds) {
    if (finding == null) throw new IllegalArgumentException("achado nulo");
    if (!metadata.id().equals(finding.ruleId())
        || !metadata.version().equals(finding.ruleVersion())
        || !metadata.category().equals(finding.category())) {
      throw new IllegalArgumentException("metadados da regra divergentes");
    }
    if (finding.key() == null || finding.key().isBlank() || finding.key().length() > 512) {
      throw new IllegalArgumentException("chave de achado ausente ou longa demais");
    }
    if (!CATEGORIES.contains(finding.category())) {
      throw new IllegalArgumentException("categoria inválida");
    }
    if (finding.confidence() == null || !CONFIDENCES.contains(finding.confidence())) {
      throw new IllegalArgumentException("confiança inválida");
    }
    if (finding.title() == null || finding.title().isBlank()
        || finding.summary() == null || finding.summary().isBlank()) {
      throw new IllegalArgumentException("texto de achado ausente");
    }
    if (finding.evidenceIds() == null || finding.evidenceIds().isEmpty()) {
      throw new IllegalArgumentException("achado sem evidência");
    }
    if (new HashSet<>(finding.evidenceIds()).size() != finding.evidenceIds().size()) {
      throw new IllegalArgumentException("evidência duplicada no achado");
    }
    for (String evidenceId : finding.evidenceIds()) {
      if (!modelEvidenceIds.contains(evidenceId)) {
        throw new IllegalArgumentException("evidência inexistente no modelo");
      }
    }
    if (finding.anchors() == null
        || finding.anchors().nodeKeys() == null
        || finding.anchors().edgeKeys() == null
        || finding.anchors().flowKeys() == null) {
      throw new IllegalArgumentException("âncoras ausentes");
    }
    for (String nodeKey : finding.anchors().nodeKeys()) {
      if (!context.nodes().containsKey(nodeKey)) {
        throw new IllegalArgumentException("âncora de nó inexistente");
      }
    }
    for (String edgeKey : finding.anchors().edgeKeys()) {
      if (!context.edges().containsKey(edgeKey)) {
        throw new IllegalArgumentException("âncora de relação inexistente");
      }
    }
    for (String flowKey : finding.anchors().flowKeys()) {
      if (context.flow(flowKey).isEmpty()) {
        throw new IllegalArgumentException("âncora de fluxo inexistente");
      }
    }
    if (finding.recommendation() == null
        || finding.recommendation().action() == null
        || finding.recommendation().action().isBlank()
        || finding.recommendation().expectedBenefit() == null
        || finding.recommendation().expectedBenefit().isBlank()
        || finding.recommendation().risks() == null
        || finding.assumptions() == null
        || finding.verification() == null
        || finding.verification().isEmpty()
        || finding.refutation() == null
        || finding.inputs() == null) {
      throw new IllegalArgumentException("campos obrigatórios do achado ausentes");
    }
    requireTextItems(finding.assumptions(), "premissas");
    requireTextItems(finding.verification(), "verificação");
    requireTextItems(finding.recommendation().risks(), "riscos");
    requireTextItems(finding.refutation(), "refutação");
  }

  private static void requireTextItems(List<String> values, String field) {
    for (String value : values) {
      if (value == null || value.isBlank()) {
        throw new IllegalArgumentException(field + " com item vazio");
      }
    }
  }
}
