package com.mirante.worker.java.facts;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** Acumula nós/arestas/diagnósticos deduplicando por chave e ordenando de forma estável. */
public final class FactCollector {

  public static final String WORKER_ID = "java-analyzer";
  public static final String WORKER_VERSION = "0.1.0";
  public static final String FACTS_VERSION = "v0";

  private final Map<String, NodeFact> nodes = new TreeMap<>();
  private final Map<String, EdgeFact> edges = new TreeMap<>();
  private final TreeSet<String> diagnosticKeys = new TreeSet<>();
  private final List<DiagnosticFact> diagnostics = new ArrayList<>();
  private final Map<String, RuleFacts.FunctionFact> ruleFunctions = new TreeMap<>();
  private final Map<String, RuleFacts.LoopFact> ruleLoops = new TreeMap<>();
  private final Map<String, RuleFacts.CallSiteFact> ruleCallSites = new TreeMap<>();
  private final Map<String, RuleFacts.AssociationFact> ruleAssociations = new TreeMap<>();
  private final Map<String, RuleFacts.AssociationAccessFact> ruleAssociationAccesses = new TreeMap<>();
  private final Map<String, RuleFacts.RepositoryQueryFact> ruleRepositoryQueries = new TreeMap<>();
  private final Map<String, RuleFacts.ConfigFact> ruleConfig = new TreeMap<>();

  public void addNode(NodeFact node) {
    nodes.merge(node.key(), normalizeNode(node), FactCollector::mergeNodes);
  }

  public void addEdge(EdgeFact edge) {
    edges.merge(edge.key(), normalizeEdge(edge), FactCollector::mergeEdges);
  }

  private static NodeFact normalizeNode(NodeFact node) {
    return new NodeFact(
        node.key(),
        node.kind(),
        node.name(),
        node.qualifiedName(),
        node.language(),
        node.moduleKey(),
        node.parentKey(),
        node.derivation(),
        node.confidence(),
        node.metadata(),
        mergeEvidence(node.evidence(), List.of()));
  }

  private static EdgeFact normalizeEdge(EdgeFact edge) {
    return new EdgeFact(
        edge.key(),
        edge.kind(),
        edge.fromKey(),
        edge.toKey(),
        edge.discriminator(),
        edge.derivation(),
        edge.confidence(),
        edge.heuristicId(),
        edge.heuristicVersion(),
        edge.attributes(),
        mergeEvidence(edge.evidence(), List.of()));
  }

  public void addDiagnostic(DiagnosticFact diagnostic) {
    String key =
        diagnostic.code()
            + "|"
            + (diagnostic.path() == null ? "" : diagnostic.path())
            + "|"
            + (diagnostic.startLine() == null ? 0 : diagnostic.startLine())
            + "|"
            + diagnostic.message();
    if (diagnosticKeys.add(key)) {
      diagnostics.add(diagnostic);
    }
  }

  public NodeFact node(String key) {
    return nodes.get(key);
  }

  public List<NodeFact> nodes() {
    return List.copyOf(nodes.values());
  }

  public List<EdgeFact> edges() {
    return List.copyOf(edges.values());
  }

  public List<DiagnosticFact> diagnostics() {
    List<DiagnosticFact> sorted = new ArrayList<>(diagnostics);
    sorted.sort(
        Comparator.comparing(DiagnosticFact::code)
            .thenComparing(d -> d.path() == null ? "" : d.path())
            .thenComparing(d -> d.startLine() == null ? 0 : d.startLine())
            .thenComparing(DiagnosticFact::message));
    return List.copyOf(sorted);
  }

  public void addRuleFunction(RuleFacts.FunctionFact fact) {
    if (fact == null) return;
    ruleFunctions.put(fact.functionKey(), fact);
  }

  public void addRuleLoop(RuleFacts.LoopFact fact) {
    if (fact == null || fact.id() == null) return;
    ruleLoops.put(fact.id(), fact);
  }

  public void addRuleCallSite(RuleFacts.CallSiteFact fact) {
    if (fact == null || fact.callerKey() == null || fact.targetKey() == null) return;
    String key =
        fact.callerKey()
            + "|"
            + fact.order()
            + "|"
            + fact.targetKey()
            + "|"
            + fact.edgeKind()
            + "|"
            + ruleEvidenceKey(fact.evidence());
    ruleCallSites.put(key, fact);
  }

  public void addRuleAssociation(RuleFacts.AssociationFact fact) {
    if (fact == null || fact.ownerTypeKey() == null || fact.fieldName() == null) return;
    ruleAssociations.put(fact.ownerTypeKey() + "|" + fact.fieldName(), fact);
  }

  public void addRuleAssociationAccess(RuleFacts.AssociationAccessFact fact) {
    if (fact == null || fact.functionKey() == null || fact.ownerTypeKey() == null) return;
    String key =
        fact.functionKey()
            + "|"
            + fact.ownerTypeKey()
            + "|"
            + fact.associationName()
            + "|"
            + String.join(",", fact.loopIds())
            + "|"
            + ruleEvidenceKey(fact.evidence());
    ruleAssociationAccesses.put(key, fact);
  }

  public void addRuleRepositoryQuery(RuleFacts.RepositoryQueryFact fact) {
    if (fact == null || fact.functionKey() == null) return;
    ruleRepositoryQueries.put(fact.functionKey(), fact);
  }

  public void addRuleConfig(RuleFacts.ConfigFact fact) {
    if (fact == null || fact.key() == null) return;
    ruleConfig.put(fact.key(), fact);
  }

  public RuleFacts ruleFacts() {
    List<RuleFacts.CallSiteFact> callSites = new ArrayList<>(ruleCallSites.values());
    callSites.sort(
        Comparator.comparing(RuleFacts.CallSiteFact::callerKey)
            .thenComparingInt(RuleFacts.CallSiteFact::order)
            .thenComparing(RuleFacts.CallSiteFact::targetKey)
            .thenComparing(RuleFacts.CallSiteFact::edgeKind)
            .thenComparing(c -> ruleEvidenceKey(c.evidence())));
    List<RuleFacts.AssociationAccessFact> accesses =
        new ArrayList<>(ruleAssociationAccesses.values());
    accesses.sort(
        Comparator.comparing(RuleFacts.AssociationAccessFact::functionKey)
            .thenComparing(RuleFacts.AssociationAccessFact::ownerTypeKey)
            .thenComparing(RuleFacts.AssociationAccessFact::associationName)
            .thenComparing(a -> ruleEvidenceKey(a.evidence()))
            .thenComparing(a -> String.join(",", a.loopIds())));
    return new RuleFacts(
        List.copyOf(ruleFunctions.values()),
        List.copyOf(ruleLoops.values()),
        List.copyOf(callSites),
        List.copyOf(ruleAssociations.values()),
        List.copyOf(accesses),
        List.copyOf(ruleRepositoryQueries.values()),
        List.copyOf(ruleConfig.values()));
  }

  private static String ruleEvidenceKey(Evidence e) {
    if (e == null) return "";
    return e.path()
        + ":"
        + e.startLine()
        + ":"
        + e.startCol()
        + "-"
        + e.endLine()
        + ":"
        + e.endCol()
        + ":"
        + e.sourceType();
  }

  private static NodeFact mergeNodes(NodeFact first, NodeFact second) {
    return new NodeFact(
        first.key(),
        first.kind(),
        first.name(),
        first.qualifiedName() != null ? first.qualifiedName() : second.qualifiedName(),
        first.language(),
        first.moduleKey() != null ? first.moduleKey() : second.moduleKey(),
        first.parentKey() != null ? first.parentKey() : second.parentKey(),
        first.derivation(),
        first.confidence() != null ? first.confidence() : second.confidence(),
        first.metadata() != null ? first.metadata() : second.metadata(),
        mergeEvidence(first.evidence(), second.evidence()));
  }

  private static EdgeFact mergeEdges(EdgeFact first, EdgeFact second) {
    boolean firstInferred = "inferred".equals(first.derivation());
    boolean secondInferred = "inferred".equals(second.derivation());
    EdgeFact primary = firstInferred && !secondInferred ? second : first;
    return new EdgeFact(
        primary.key(),
        primary.kind(),
        primary.fromKey(),
        primary.toKey(),
        primary.discriminator(),
        primary.derivation(),
        primary.confidence(),
        primary.heuristicId(),
        primary.heuristicVersion(),
        primary.attributes(),
        mergeEvidence(first.evidence(), second.evidence()));
  }

  static List<Evidence> mergeEvidence(List<Evidence> a, List<Evidence> b) {
    Map<String, Evidence> merged = new TreeMap<>();
    for (Evidence e : a) merged.put(evidenceKey(e), e);
    for (Evidence e : b) merged.putIfAbsent(evidenceKey(e), e);
    List<Evidence> sorted = new ArrayList<>(merged.values());
    sorted.sort(
        Comparator.comparing(Evidence::path)
            .thenComparingInt(Evidence::startLine)
            .thenComparingInt(Evidence::startCol)
            .thenComparingInt(Evidence::endLine)
            .thenComparingInt(Evidence::endCol)
            .thenComparing(Evidence::sourceType));
    return List.copyOf(sorted);
  }

  private static String evidenceKey(Evidence e) {
    return e.path()
        + ":"
        + e.startLine()
        + ":"
        + e.startCol()
        + "-"
        + e.endLine()
        + ":"
        + e.endCol()
        + ":"
        + e.sourceType();
  }
}
