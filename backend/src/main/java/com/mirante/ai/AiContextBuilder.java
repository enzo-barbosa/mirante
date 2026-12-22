package com.mirante.ai;

import com.mirante.model.ModelFinding;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Monta o contexto seletivo e determinístico da IA a partir de um run persistido. */
@Service
public class AiContextBuilder {

  public static final int DEFAULT_TOKEN_BUDGET = 8000;
  public static final int MIN_TOKEN_BUDGET = 256;
  public static final int MAX_TOKEN_BUDGET = 32000;
  public static final int MAX_NODES = 40;
  public static final int MAX_EDGES = 60;
  public static final int MAX_FLOWS = 10;
  public static final int MAX_FLOW_STEPS = 60;
  public static final int MAX_FINDINGS = 20;
  public static final int MAX_EVIDENCE = 12;
  public static final int MAX_EVIDENCE_LINES = 40;
  public static final int MAX_EVIDENCE_CHARS = 4000;
  public static final int MAX_QUESTION_CHARS = 2000;

  private static final Set<String> KINDS = Set.of("module", "flow", "finding", "question");
  private static final Comparator<ModelFinding> FINDING_ORDER =
      Comparator.comparing(ModelFinding::ruleId, Comparator.nullsFirst(String::compareTo))
          .thenComparing(ModelFinding::key, Comparator.nullsFirst(String::compareTo));

  private final AiRunReader reader;

  public AiContextBuilder(AiRunReader reader) {
    this.reader = reader;
  }

  public AiContext build(UUID runId, String kind, String targetKey, String question) {
    return build(runId, kind, targetKey, question, DEFAULT_TOKEN_BUDGET);
  }

  public AiContext build(
      UUID runId, String kind, String targetKey, String question, int tokenBudget) {
    if (runId == null) throw invalid("runId obrigatório");
    String normalizedKind = kind == null ? "" : kind.trim();
    if (!KINDS.contains(normalizedKind)) throw invalid("kind inválido");
    if (tokenBudget < MIN_TOKEN_BUDGET || tokenBudget > MAX_TOKEN_BUDGET) {
      throw invalid("tokenBudget inválido");
    }
    String normalizedTarget;
    String normalizedQuestion = null;
    if ("question".equals(normalizedKind)) {
      if (targetKey != null && !targetKey.isBlank()) throw invalid("targetKey não se aplica a pergunta");
      if (question == null || question.isBlank() || question.length() > MAX_QUESTION_CHARS) {
        throw invalid("pergunta inválida");
      }
      normalizedTarget = null;
      normalizedQuestion = question;
    } else {
      if (targetKey == null || targetKey.isBlank() || targetKey.length() > 512) {
        throw invalid("targetKey inválido");
      }
      if (question != null && !question.isBlank()) throw invalid("question não se aplica a explicação");
      normalizedTarget = targetKey;
    }

    java.util.Optional<AiRunMaterial> loaded =
        reader.load(runId, normalizedKind, normalizedTarget);
    if (loaded == null || loaded.isEmpty() || loaded.get() == null) {
      throw new AiContextException(notFoundCode(normalizedKind), "Alvo não encontrado");
    }
    AiRunMaterial material = loaded.get();

    Assembly assembly = new Assembly(tokenBudget);
    assembly.truncated = material.truncated();
    assembly.omittedEvidence += Math.max(0, material.unavailableEvidence());

    List<AiRunMaterial.NodeData> nodes = uniqueNodes(material.nodes());
    addNodes(assembly, prioritize(nodes, "module".equals(normalizedKind) ? normalizedTarget : null));

    List<AiRunMaterial.FlowData> flows = uniqueFlows(material.flows());
    addFlows(assembly, prioritize(flows, "flow".equals(normalizedKind) ? normalizedTarget : null));

    List<ModelFinding> findings = uniqueFindings(material.findings());
    addFindings(
        assembly, prioritizeFindings(findings, "finding".equals(normalizedKind) ? normalizedTarget : null));

    List<AiRunMaterial.EdgeData> edges = uniqueEdges(material.edges());
    addEdges(assembly, prioritize(edges, null));

    List<AiRunMaterial.EvidenceData> evidence = uniqueEvidence(material.evidence());
    addEvidence(assembly, evidence);

    List<String> gaps = new ArrayList<>();
    if (assembly.truncated) gaps.add("contexto truncado por orçamento ou limites");
    if (assembly.omittedEvidence > 0) {
      gaps.add(assembly.omittedEvidence + " evidência(s) omitida(s)");
    }

    List<String> nodeKeys = sortedKeys(assembly.nodes.stream().map(AiContext.ContextNode::key).toList());
    List<String> edgeKeys = sortedKeys(assembly.edges.stream().map(AiContext.ContextEdge::key).toList());
    List<String> flowKeys = sortedKeys(assembly.flows.stream().map(AiContext.ContextFlow::key).toList());
    List<String> findingKeys =
        sortedKeys(assembly.findings.stream().map(ModelFinding::key).toList());
    List<String> evidenceIds =
        sortedKeys(assembly.evidence.stream().map(AiContext.ContextEvidence::id).toList());
    ContextManifest manifest =
        new ContextManifest(
            runId,
            normalizedKind,
            normalizedTarget,
            ContextManifest.CONTEXT_VERSION,
            nodeKeys,
            edgeKeys,
            flowKeys,
            findingKeys,
            evidenceIds,
            assembly.used,
            tokenBudget,
            assembly.truncated,
            assembly.redactions,
            assembly.omittedEvidence);
    return new AiContext(
        runId,
        normalizedKind,
        normalizedTarget,
        normalizedQuestion,
        List.copyOf(gaps),
        manifest,
        List.copyOf(assembly.nodes),
        List.copyOf(assembly.edges),
        List.copyOf(assembly.flows),
        List.copyOf(assembly.findings),
        List.copyOf(assembly.evidence));
  }

  private void addNodes(Assembly a, List<AiRunMaterial.NodeData> candidates) {
    Set<String> seen = new LinkedHashSet<>();
    for (AiRunMaterial.NodeData node : candidates) {
      if (!seen.add(node.key())) continue;
      if (a.nodes.size() >= MAX_NODES) {
        a.truncated = true;
        continue;
      }
      SecretRedactor.ObjectResult metadata =
          SecretRedactor.redactObject(node.metadata() == null ? Map.of() : node.metadata());
      @SuppressWarnings("unchecked")
      Map<String, Object> redactedMetadata = (Map<String, Object>) metadata.value();
      int cost =
          estimateTokens(
              String.valueOf(node.key())
                  + "|"
                  + node.kind()
                  + "|"
                  + node.name()
                  + "|"
                  + node.qualifiedName()
                  + "|"
                  + node.layer()
                  + "|"
                  + node.derivation()
                  + "|"
                  + node.confidence()
                  + "|"
                  + redactedMetadata);
      if (!a.fits(cost)) {
        a.truncated = true;
        continue;
      }
      a.used += cost;
      a.redactions += metadata.redactions();
      a.nodes.add(
          new AiContext.ContextNode(
              node.key(),
              node.kind(),
              node.name(),
              node.qualifiedName(),
              node.layer(),
              node.derivation(),
              node.confidence(),
              redactedMetadata,
              node.evidenceIds()));
    }
  }

  private void addEdges(Assembly a, List<AiRunMaterial.EdgeData> candidates) {
    Set<String> seen = new LinkedHashSet<>();
    for (AiRunMaterial.EdgeData edge : candidates) {
      if (!seen.add(edge.key())) continue;
      if (a.edges.size() >= MAX_EDGES) {
        a.truncated = true;
        continue;
      }
      SecretRedactor.ObjectResult attributes =
          SecretRedactor.redactObject(edge.attributes() == null ? Map.of() : edge.attributes());
      @SuppressWarnings("unchecked")
      Map<String, Object> redactedAttributes = (Map<String, Object>) attributes.value();
      int cost =
          estimateTokens(
              edge.key()
                  + "|"
                  + edge.kind()
                  + "|"
                  + edge.fromKey()
                  + "|"
                  + edge.toKey()
                  + "|"
                  + edge.discriminator()
                  + "|"
                  + edge.derivation()
                  + "|"
                  + edge.confidence()
                  + "|"
                  + redactedAttributes);
      if (!a.fits(cost)) {
        a.truncated = true;
        continue;
      }
      a.used += cost;
      a.redactions += attributes.redactions();
      a.edges.add(
          new AiContext.ContextEdge(
              edge.key(),
              edge.kind(),
              edge.fromKey(),
              edge.toKey(),
              edge.discriminator(),
              edge.derivation(),
              edge.confidence(),
              redactedAttributes,
              edge.evidenceIds()));
    }
  }

  private void addFlows(Assembly a, List<AiRunMaterial.FlowData> candidates) {
    Set<String> seen = new LinkedHashSet<>();
    int stepsRemaining = MAX_FLOW_STEPS;
    for (AiRunMaterial.FlowData flow : candidates) {
      if (!seen.add(flow.key())) continue;
      if (a.flows.size() >= MAX_FLOWS) {
        a.truncated = true;
        continue;
      }
      List<AiRunMaterial.FlowStepData> rawSteps = flow.steps();
      boolean flowTruncated = flow.truncated();
      List<AiRunMaterial.FlowStepData> limited = new ArrayList<>();
      for (AiRunMaterial.FlowStepData step : rawSteps) {
        if (limited.size() >= stepsRemaining) {
          flowTruncated = true;
          break;
        }
        limited.add(step);
      }
      stepsRemaining -= limited.size();
      if (flowTruncated) a.truncated = true;
      List<AiContext.ContextFlowStep> steps = new ArrayList<>(limited.size());
      StringBuilder costText = new StringBuilder();
      costText.append(flow.key()).append('|').append(flow.entryNodeKey()).append('|').append(flow.scope());
      for (AiRunMaterial.FlowStepData step : limited) {
        steps.add(
            new AiContext.ContextFlowStep(
                step.stepKey(),
                step.parentStepKey(),
                step.nodeKey(),
                step.nodeKind(),
                step.nodeName(),
                step.viaEdgeKey(),
                step.viaEdgeKind(),
                step.viaEdgeFromKey(),
                step.viaEdgeToKey(),
                step.viaEdgeDerivation(),
                step.depth(),
                step.branchIndex(),
                step.primary(),
                step.cycleTargetStepKey()));
        costText
            .append('|')
            .append(step.stepKey())
            .append('|')
            .append(step.nodeKey())
            .append('|')
            .append(step.viaEdgeKey())
            .append('|')
            .append(step.depth())
            .append('|')
            .append(step.branchIndex());
      }
      int cost = estimateTokens(costText.toString());
      if (!a.fits(cost)) {
        a.truncated = true;
        continue;
      }
      a.used += cost;
      a.flows.add(
          new AiContext.ContextFlow(
              flow.key(),
              flow.entryNodeKey(),
              flow.scope(),
              flow.builderVersion(),
              flowTruncated,
              steps));
    }
  }

  private void addFindings(Assembly a, List<ModelFinding> candidates) {
    Set<String> seen = new LinkedHashSet<>();
    for (ModelFinding original : candidates) {
      if (!seen.add(original.key())) continue;
      if (a.findings.size() >= MAX_FINDINGS) {
        a.truncated = true;
        continue;
      }
      int[] redactionCount = {0};
      ModelFinding finding = redactFinding(original, redactionCount);
      int cost =
          estimateTokens(
              finding.key()
                  + "|"
                  + finding.ruleId()
                  + "|"
                  + finding.category()
                  + "|"
                  + finding.confidence()
                  + "|"
                  + finding.title()
                  + "|"
                  + finding.summary()
                  + "|"
                  + String.valueOf(finding.anchors())
                  + "|"
                  + finding.assumptions()
                  + "|"
                  + finding.verification()
                  + "|"
                  + String.valueOf(finding.recommendation())
                  + "|"
                  + finding.refutation()
                  + "|"
                  + String.valueOf(finding.inputs()));
      if (!a.fits(cost)) {
        a.truncated = true;
        continue;
      }
      a.used += cost;
      a.redactions += redactionCount[0];
      a.findings.add(finding);
    }
  }

  private static ModelFinding redactFinding(ModelFinding finding, int[] count) {
    List<String> assumptions = redactList(finding.assumptions(), count);
    List<String> verification = redactList(finding.verification(), count);
    List<String> refutation = redactList(finding.refutation(), count);
    ModelFinding.Recommendation recommendation = finding.recommendation();
    ModelFinding.Recommendation redactedRecommendation =
        recommendation == null
            ? null
            : new ModelFinding.Recommendation(
                redactText(recommendation.action(), count),
                redactText(recommendation.expectedBenefit(), count),
                redactList(recommendation.risks(), count));
    SecretRedactor.ObjectResult inputs =
        SecretRedactor.redactObject(finding.inputs() == null ? Map.of() : finding.inputs());
    count[0] += inputs.redactions();
    @SuppressWarnings("unchecked")
    Map<String, Object> redactedInputs = (Map<String, Object>) inputs.value();
    return new ModelFinding(
        finding.key(),
        finding.ruleId(),
        finding.ruleVersion(),
        finding.category(),
        finding.confidence(),
        redactText(finding.title(), count),
        redactText(finding.summary(), count),
        finding.anchors(),
        finding.evidenceIds(),
        assumptions,
        verification,
        redactedRecommendation,
        refutation,
        redactedInputs);
  }

  private static List<String> redactList(List<String> values, int[] count) {
    if (values == null) return List.of();
    List<String> out = new ArrayList<>(values.size());
    for (String value : values) out.add(redactText(value, count));
    return List.copyOf(out);
  }

  private static String redactText(String value, int[] count) {
    if (value == null) return null;
    SecretRedactor.Result result = SecretRedactor.redact(value);
    count[0] += result.redactions();
    return result.text();
  }

  private void addEvidence(Assembly a, List<AiRunMaterial.EvidenceData> candidates) {
    int included = 0;
    for (AiRunMaterial.EvidenceData evidence : candidates) {
      if (included >= MAX_EVIDENCE) {
        a.truncated = true;
        continue;
      }
      if (SecretRedactor.isSensitivePath(evidence.path())) {
        a.omittedEvidence++;
        continue;
      }
      List<AiRunMaterial.LineData> rawLines = new ArrayList<>(evidence.lines());
      rawLines.sort(Comparator.comparingInt(AiRunMaterial.LineData::line));
      if (rawLines.isEmpty()) {
        a.omittedEvidence++;
        continue;
      }
      List<AiContext.EvidenceLine> lines = new ArrayList<>();
      int chars = 0;
      int evRedactions = 0;
      boolean evTruncated = false;
      for (AiRunMaterial.LineData rawLine : rawLines) {
        if (lines.size() >= MAX_EVIDENCE_LINES) {
          evTruncated = true;
          break;
        }
        SecretRedactor.Result redacted =
            SecretRedactor.redact(rawLine.text() == null ? "" : rawLine.text());
        evRedactions += redacted.redactions();
        String text = redacted.text();
        int remaining = MAX_EVIDENCE_CHARS - chars;
        if (remaining <= 0) {
          evTruncated = true;
          break;
        }
        if (text.length() > remaining) {
          text = truncate(text, remaining);
          evTruncated = true;
        }
        lines.add(new AiContext.EvidenceLine(rawLine.line(), text));
        chars += text.length();
        if (evTruncated) break;
      }
      if (lines.isEmpty()) {
        a.omittedEvidence++;
        continue;
      }
      String renderedText = lines.stream().map(AiContext.EvidenceLine::text).reduce("", (x, y) -> x + "\n" + y);
      int cost =
          estimateTokens(
              evidence.id()
                  + "|"
                  + evidence.path()
                  + "|"
                  + evidence.startLine()
                  + "|"
                  + evidence.endLine()
                  + "|"
                  + evidence.sourceType()
                  + renderedText);
      if (!a.fits(cost)) {
        a.omittedEvidence++;
        a.truncated = true;
        continue;
      }
      a.used += cost;
      a.redactions += evRedactions;
      if (evTruncated) a.truncated = true;
      included++;
      a.evidence.add(
          new AiContext.ContextEvidence(
              evidence.id(),
              evidence.path(),
              evidence.startLine(),
              evidence.startCol(),
              evidence.endLine(),
              evidence.endCol(),
              evidence.sourceType(),
              lines,
              evRedactions > 0,
              evTruncated));
    }
  }

  private static List<AiRunMaterial.NodeData> uniqueNodes(List<AiRunMaterial.NodeData> nodes) {
    Map<String, AiRunMaterial.NodeData> byKey = new TreeMap<>();
    for (AiRunMaterial.NodeData node : nodes) {
      if (node != null && node.key() != null) byKey.putIfAbsent(node.key(), node);
    }
    return List.copyOf(byKey.values());
  }

  private static List<AiRunMaterial.EdgeData> uniqueEdges(List<AiRunMaterial.EdgeData> edges) {
    Map<String, AiRunMaterial.EdgeData> byKey = new TreeMap<>();
    for (AiRunMaterial.EdgeData edge : edges) {
      if (edge != null && edge.key() != null) byKey.putIfAbsent(edge.key(), edge);
    }
    return List.copyOf(byKey.values());
  }

  private static List<AiRunMaterial.FlowData> uniqueFlows(List<AiRunMaterial.FlowData> flows) {
    Map<String, AiRunMaterial.FlowData> byKey = new TreeMap<>();
    for (AiRunMaterial.FlowData flow : flows) {
      if (flow != null && flow.key() != null) byKey.putIfAbsent(flow.key(), flow);
    }
    return List.copyOf(byKey.values());
  }

  private static List<ModelFinding> uniqueFindings(List<ModelFinding> findings) {
    Map<String, ModelFinding> byKey = new TreeMap<>();
    for (ModelFinding finding : findings) {
      if (finding != null && finding.key() != null) byKey.putIfAbsent(finding.key(), finding);
    }
    List<ModelFinding> sorted = new ArrayList<>(byKey.values());
    sorted.sort(FINDING_ORDER);
    return List.copyOf(sorted);
  }

  private static List<AiRunMaterial.EvidenceData> uniqueEvidence(
      List<AiRunMaterial.EvidenceData> evidence) {
    Map<String, AiRunMaterial.EvidenceData> byId = new TreeMap<>();
    for (AiRunMaterial.EvidenceData item : evidence) {
      if (item != null && item.id() != null) byId.putIfAbsent(item.id(), item);
    }
    return List.copyOf(byId.values());
  }

  private static <T> List<T> prioritize(List<T> sorted, String targetKey) {
    if (targetKey == null) return sorted;
    List<T> result = new ArrayList<>(sorted.size());
    for (T item : sorted) {
      if (itemKey(item).equals(targetKey)) result.add(item);
    }
    for (T item : sorted) {
      if (!itemKey(item).equals(targetKey)) result.add(item);
    }
    return result;
  }

  private static List<ModelFinding> prioritizeFindings(
      List<ModelFinding> sorted, String targetKey) {
    if (targetKey == null) return sorted;
    List<ModelFinding> result = new ArrayList<>(sorted.size());
    for (ModelFinding finding : sorted) {
      if (targetKey.equals(finding.key())) result.add(finding);
    }
    for (ModelFinding finding : sorted) {
      if (!targetKey.equals(finding.key())) result.add(finding);
    }
    return result;
  }

  private static String itemKey(Object item) {
    if (item instanceof AiRunMaterial.NodeData node) return node.key();
    if (item instanceof AiRunMaterial.EdgeData edge) return edge.key();
    if (item instanceof AiRunMaterial.FlowData flow) return flow.key();
    if (item instanceof AiRunMaterial.EvidenceData evidence) return evidence.id();
    return "";
  }

  private static List<String> sortedKeys(List<String> keys) {
    TreeSet<String> sorted = new TreeSet<>();
    for (String key : keys) {
      if (key != null) sorted.add(key);
    }
    return List.copyOf(sorted);
  }

  private static String notFoundCode(String kind) {
    return switch (kind) {
      case "module" -> "MODULE_NOT_FOUND";
      case "flow" -> "FLOW_NOT_FOUND";
      case "finding" -> "FINDING_NOT_FOUND";
      default -> "RUN_NOT_FOUND";
    };
  }

  private static AiContextException invalid(String message) {
    return new AiContextException("INVALID_PARAMETER", message);
  }

  private static int estimateTokens(String value) {
    if (value == null || value.isEmpty()) return 0;
    return (value.getBytes(StandardCharsets.UTF_8).length + 2) / 3;
  }

  private static String truncate(String value, int maxChars) {
    if (value.length() <= maxChars) return value;
    int end = Math.max(0, maxChars);
    if (end > 0 && Character.isHighSurrogate(value.charAt(end - 1))) end--;
    return value.substring(0, end);
  }

  private static final class Assembly {
    final int budget;
    int used;
    boolean truncated;
    int redactions;
    int omittedEvidence;
    final List<AiContext.ContextNode> nodes = new ArrayList<>();
    final List<AiContext.ContextEdge> edges = new ArrayList<>();
    final List<AiContext.ContextFlow> flows = new ArrayList<>();
    final List<ModelFinding> findings = new ArrayList<>();
    final List<AiContext.ContextEvidence> evidence = new ArrayList<>();

    Assembly(int budget) {
      this.budget = budget;
    }

    boolean fits(int cost) {
      return used + cost <= budget;
    }
  }
}
