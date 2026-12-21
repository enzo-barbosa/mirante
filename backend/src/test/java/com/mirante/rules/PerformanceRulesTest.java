package com.mirante.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.correlation.FactsArtifact;
import com.mirante.model.ModelArtifact;
import com.mirante.model.ModelDiagnostic;
import com.mirante.model.ModelFinding;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PerformanceRulesTest {

  private static RuleResult apply(Rule rule, ModelArtifact model, FactsArtifact facts) {
    return new RuleEngine(List.of(rule)).apply(model, List.of(facts));
  }

  private static FactsArtifact.RuleFacts factsOf(
      List<FactsArtifact.FunctionRule> functions,
      List<FactsArtifact.LoopRule> loops,
      List<FactsArtifact.CallSiteRule> callSites,
      List<FactsArtifact.AssociationRule> associations,
      List<FactsArtifact.AssociationAccessRule> accesses,
      List<FactsArtifact.RepositoryQueryRule> queries) {
    return RulesTestSupport.ruleFacts(
        functions, loops, callSites, associations, accesses, queries, List.of());
  }

  // ---- PERF-001

  private record Perf001Fixture(ModelArtifact model, FactsArtifact facts, String caller, String repo) {}

  private static Perf001Fixture perf001Fixture(
      boolean iteratesCollection,
      boolean inLoop,
      boolean targetIsRepository,
      String derivation,
      String confidence,
      int line,
      List<String> extraLoopIds) {
    String caller = "function:java:p.Service#run()";
    String repo = "function:java:p.Repo#findById(Long)";
    String owner = "type:java:p.Repo";
    FactsArtifact.Evidence loopEv = RulesTestSupport.codeEvidence("p/Service.java", line);
    FactsArtifact.Evidence callEv = RulesTestSupport.codeEvidence("p/Service.java", line + 2);
    RulesTestSupport.ModelBuilder builder =
        new RulesTestSupport.ModelBuilder()
            .evidence("ev-loop", loopEv)
            .evidence("ev-call", callEv)
            .node("type:java:p.Service", "type", "Service", null, "service", List.of("ev-call"))
            .node(caller, "function", "run", "type:java:p.Service", null, List.of("ev-call"))
            .node(repo, "function", "findById", owner, null, List.of("ev-call"));
    if (targetIsRepository) {
      builder
          .node(owner, "type", "Repo", null, "repository", List.of("ev-call"))
          .node("table:postgres:public.t", "table", "t", null, null, List.of("ev-call"))
          .edge("edge:reads:1", "reads", repo, "table:postgres:public.t", "inferred", Map.of(), List.of("ev-call"));
    } else {
      builder.node(owner, "type", "Repo", null, "service", List.of("ev-call"));
    }
    ModelArtifact model =
        builder
            .edge("edge:calls:1", "calls", caller, repo, derivation, Map.of(), List.of("ev-call"))
            .build();
    FactsArtifact.LoopRule loop =
        new FactsArtifact.LoopRule("loop:1234567890abcdef", caller, "foreach", iteratesCollection, loopEv);
    List<String> loopIds = new ArrayList<>();
    if (inLoop) loopIds.add(loop.id());
    loopIds.addAll(extraLoopIds);
    FactsArtifact.CallSiteRule site =
        RulesTestSupport.callSite(
            caller,
            repo,
            "calls",
            derivation,
            confidence,
            "spring-data-crud".equals(confidence) ? null : null,
            0,
            true,
            "block:1234567890abcdef",
            0,
            List.of(),
            List.of("id"),
            loopIds,
            callEv);
    FactsArtifact facts =
        RulesTestSupport.facts(
            factsOf(List.of(), List.of(loop), List.of(site), List.of(), List.of(), List.of()));
    return new Perf001Fixture(model, facts, caller, repo);
  }

  @Test
  void perf001PositiveResolvedRepositoryCallInsideIteratingLoop() {
    Perf001Fixture fixture = perf001Fixture(true, true, true, "resolved", null, 10, List.of());
    RuleResult result = apply(new QueryInLoopRule(), fixture.model(), fixture.facts());
    assertThat(result.model().findings()).hasSize(1);
    ModelFinding finding = result.model().findings().get(0);
    assertThat(finding.ruleId()).isEqualTo("PERF-001");
    assertThat(finding.category()).isEqualTo("risk_pattern");
    assertThat(finding.confidence()).isEqualTo("high");
    assertThat(finding.evidenceIds()).containsExactly("ev-call", "ev-loop");
    assertThat(finding.anchors().nodeKeys()).containsExactlyInAnyOrder(fixture.caller(), fixture.repo());
    assertThat(finding.anchors().edgeKeys()).containsExactly("edge:calls:1");
    assertThat(finding.recommendation().action()).isNotBlank();
    assertThat(finding.inputs()).containsKeys("callerKey", "targetKey", "loopIds");
  }

  @Test
  void perf001NegativeCasesAndConfidencePolicy() {
    // laço que não itera coleção
    assertThat(
            apply(
                    new QueryInLoopRule(),
                    perf001Fixture(true, true, true, "resolved", null, 10, List.of()).model(),
                    perf001Fixture(true, true, true, "resolved", null, 10, List.of()).facts())
                .model()
                .findings())
        .hasSize(1);
    Perf001Fixture nonIterating = perf001Fixture(false, true, true, "resolved", null, 10, List.of());
    assertThat(apply(new QueryInLoopRule(), nonIterating.model(), nonIterating.facts()).model().findings()).isEmpty();
    // chamada fora do laço (header)
    Perf001Fixture outside = perf001Fixture(true, false, true, "resolved", null, 10, List.of());
    assertThat(apply(new QueryInLoopRule(), outside.model(), outside.facts()).model().findings()).isEmpty();
    // alvo não repositório
    Perf001Fixture notRepo = perf001Fixture(true, true, false, "resolved", null, 10, List.of());
    assertThat(apply(new QueryInLoopRule(), notRepo.model(), notRepo.facts()).model().findings()).isEmpty();
    // inferido com confiança média
    Perf001Fixture inferred = perf001Fixture(true, true, true, "inferred", "medium", 10, List.of());
    ModelFinding medium = apply(new QueryInLoopRule(), inferred.model(), inferred.facts()).model().findings().get(0);
    assertThat(medium.confidence()).isEqualTo("medium");
    // inferido com confiança baixa -> descartado pelo motor
    Perf001Fixture lowFixture = perf001Fixture(true, true, true, "inferred", "low", 10, List.of());
    RuleResult low = apply(new QueryInLoopRule(), lowFixture.model(), lowFixture.facts());
    assertThat(low.model().findings()).isEmpty();
    assertThat(low.model().diagnostics()).anySatisfy(d -> assertThat(d.code()).isEqualTo("RULE_LOW_CONFIDENCE"));
  }

  @Test
  void perf001FingerprintIgnoresLineAndGroupsMultipleLoops() {
    Perf001Fixture first = perf001Fixture(true, true, true, "resolved", null, 10, List.of());
    Perf001Fixture shifted = perf001Fixture(true, true, true, "resolved", null, 90, List.of());
    ModelFinding a = apply(new QueryInLoopRule(), first.model(), first.facts()).model().findings().get(0);
    ModelFinding b = apply(new QueryInLoopRule(), shifted.model(), shifted.facts()).model().findings().get(0);
    assertThat(a.key()).isEqualTo(b.key());
    assertThat(a.key()).startsWith("finding:PERF-001:").hasSize("finding:PERF-001:".length() + 24);

    Perf001Fixture fixture = perf001Fixture(true, true, true, "resolved", null, 10, List.of());
    FactsArtifact.RuleFacts rf = fixture.facts().ruleFacts();
    FactsArtifact.LoopRule loop2 =
        new FactsArtifact.LoopRule(
            "loop:second123456789",
            fixture.caller(),
            "for",
            true,
            rf.loops().get(0).evidence());
    FactsArtifact.CallSiteRule extra =
        RulesTestSupport.callSite(
            fixture.caller(),
            fixture.repo(),
            "calls",
            "resolved",
            null,
            null,
            1,
            true,
            "block:1234567890abcdef",
            0,
            List.of(),
            List.of("id"),
            List.of(loop2.id()),
            rf.callSites().get(0).evidence());
    FactsArtifact factsWithTwoLoops =
        RulesTestSupport.facts(
            factsOf(
                List.of(),
                List.of(rf.loops().get(0), loop2),
                List.of(rf.callSites().get(0), extra),
                List.of(),
                List.of(),
                List.of()));
    RuleResult grouped = apply(new QueryInLoopRule(), fixture.model(), factsWithTwoLoops);
    assertThat(grouped.model().findings()).hasSize(1);
    assertThat(grouped.model().findings().get(0).inputs().toString())
        .contains(rf.loops().get(0).id(), loop2.id());
  }

  // ---- PERF-002

  private record Perf002Fixture(ModelArtifact model, FactsArtifact facts) {}

  private static Perf002Fixture perf002Fixture(
      String fetch, boolean inLoop, boolean iteratesCollection, boolean joinFetch, boolean entityGraph, boolean mappedTable) {
    String owner = "type:java:o.Order";
    String table = "table:postgres:public.orders";
    String function = "function:java:o.Service#load()";
    String queryFunction = "function:java:o.OrderRepository#findWithGraph()";
    FactsArtifact.Evidence accessEv = RulesTestSupport.codeEvidence("o/Service.java", 40);
    FactsArtifact.Evidence assocEv = RulesTestSupport.codeEvidence("o/Order.java", 10);
    FactsArtifact.Evidence loopEv = RulesTestSupport.codeEvidence("o/Service.java", 38);
    FactsArtifact.Evidence queryEv = RulesTestSupport.codeEvidence("o/OrderRepository.java", 12);
    RulesTestSupport.ModelBuilder builder =
        new RulesTestSupport.ModelBuilder()
            .evidence("ev-access", accessEv)
            .evidence("ev-assoc", assocEv)
            .evidence("ev-loop", loopEv)
            .node(owner, "type", "Order", null, "entity", List.of("ev-assoc"))
            .node(function, "function", "load", null, null, List.of("ev-access"))
            .node(table, "table", "orders", null, null, List.of("ev-assoc"));
    if (mappedTable) {
      builder.edge("edge:maps_to:1", "maps_to", owner, table, "direct", Map.of(), List.of("ev-assoc"));
    }
    if (joinFetch || entityGraph) {
      builder
          .evidence("ev-query", queryEv)
          .node(queryFunction, "function", "findWithGraph", null, null, List.of("ev-query"))
          .edge("edge:reads:q", "reads", queryFunction, table, "inferred", Map.of(), List.of("ev-query"));
    }
    ModelArtifact model = builder.build();
    FactsArtifact.LoopRule loop =
        new FactsArtifact.LoopRule("loop:abcdef0123456789", function, "foreach", iteratesCollection, loopEv);
    FactsArtifact.AssociationRule association =
        new FactsArtifact.AssociationRule(owner, "o.Order", "items", "OrderItem", "OneToMany", fetch, false, assocEv);
    FactsArtifact.AssociationAccessRule access =
        new FactsArtifact.AssociationAccessRule(
            function, owner, "items", fetch, inLoop ? List.of(loop.id()) : List.of(), accessEv);
    List<FactsArtifact.RepositoryQueryRule> queries = new ArrayList<>();
    if (joinFetch || entityGraph) {
      queries.add(
          new FactsArtifact.RepositoryQueryRule(
              queryFunction, List.of(), joinFetch, entityGraph, queryEv));
    }
    FactsArtifact facts =
        RulesTestSupport.facts(
            factsOf(List.of(), List.of(loop), List.of(), List.of(association), List.of(access), queries));
    return new Perf002Fixture(model, facts);
  }

  @Test
  void perf002PositiveLazyAssociationInIteratingLoop() {
    Perf002Fixture fixture = perf002Fixture("LAZY", true, true, false, false, true);
    RuleResult result = apply(new LazyAssociationInLoopRule(), fixture.model(), fixture.facts());
    assertThat(result.model().findings()).hasSize(1);
    ModelFinding finding = result.model().findings().get(0);
    assertThat(finding.ruleId()).isEqualTo("PERF-002");
    assertThat(finding.category()).isEqualTo("risk_pattern");
    assertThat(finding.confidence()).isEqualTo("medium");
    assertThat(finding.evidenceIds()).containsExactly("ev-access", "ev-assoc", "ev-loop");
    assertThat(finding.anchors().nodeKeys())
        .containsExactly("function:java:o.Service#load()", "type:java:o.Order");
  }

  @Test
  void perf002NegativeCasesAndFetchMitigation() {
    Perf002Fixture eager = perf002Fixture("EAGER", true, true, false, false, true);
    assertThat(apply(new LazyAssociationInLoopRule(), eager.model(), eager.facts()).model().findings()).isEmpty();

    Perf002Fixture outside = perf002Fixture("LAZY", false, true, false, false, true);
    assertThat(apply(new LazyAssociationInLoopRule(), outside.model(), outside.facts()).model().findings()).isEmpty();

    Perf002Fixture nonIterating = perf002Fixture("LAZY", true, false, false, false, true);
    assertThat(apply(new LazyAssociationInLoopRule(), nonIterating.model(), nonIterating.facts()).model().findings()).isEmpty();

    Perf002Fixture joinFetch = perf002Fixture("LAZY", true, true, true, false, true);
    assertThat(apply(new LazyAssociationInLoopRule(), joinFetch.model(), joinFetch.facts()).model().findings()).isEmpty();

    Perf002Fixture entityGraph = perf002Fixture("LAZY", true, true, false, true, true);
    assertThat(apply(new LazyAssociationInLoopRule(), entityGraph.model(), entityGraph.facts()).model().findings()).isEmpty();

    // sem maps_to no modelo, joinFetch suprime de forma conservadora
    Perf002Fixture unmapped = perf002Fixture("LAZY", true, true, true, false, false);
    assertThat(apply(new LazyAssociationInLoopRule(), unmapped.model(), unmapped.facts()).model().findings()).isEmpty();
  }

  // ---- PERF-003

  private record Perf003Fixture(ModelArtifact model, FactsArtifact facts, String caller, String repo, String external) {}

  private static Perf003Fixture perf003Fixture(
      boolean transactional,
      boolean dependent,
      boolean looped,
      boolean missingRead,
      boolean sameBlock) {
    String caller = "function:java:s.Service#run()";
    String repo = "function:java:s.Repo#find()";
    String ext = "external_service:http:https://api.example.com";
    String table = "table:postgres:public.t";
    FactsArtifact.Evidence ev1 = RulesTestSupport.codeEvidence("s/Service.java", 20);
    FactsArtifact.Evidence ev2 = RulesTestSupport.codeEvidence("s/Service.java", 21);
    RulesTestSupport.ModelBuilder builder =
        new RulesTestSupport.ModelBuilder()
            .evidence("ev-call-1", ev1)
            .evidence("ev-call-2", ev2)
            .node("type:java:s.Repo", "type", "Repo", null, "repository", List.of("ev-call-2"))
            .node(caller, "function", "run", "type:java:s.Service", null, List.of("ev-call-1"))
            .node(repo, "function", "find", "type:java:s.Repo", null, List.of("ev-call-2"))
            .node(ext, "external_service", "api.example.com", null, null, List.of("ev-call-1"))
            .node(table, "table", "t", null, null, List.of("ev-call-2"))
            .edge("edge:calls_external:1", "calls_external", caller, ext, "inferred", Map.of(), List.of("ev-call-1"))
            .edge("edge:calls:1", "calls", caller, repo, "resolved", Map.of(), List.of("ev-call-2"));
    if (!missingRead) {
      builder.edge("edge:reads:1", "reads", repo, table, "inferred", Map.of(), List.of("ev-call-2"));
    }
    ModelArtifact model = builder.build();
    FactsArtifact.FunctionRule function =
        new FactsArtifact.FunctionRule(caller, "void", false, transactional, false, false);
    String block1 = "block:1111111111111111";
    String block2 = sameBlock ? block1 : "block:2222222222222222";
    FactsArtifact.CallSiteRule first =
        RulesTestSupport.callSite(
            caller, ext, "calls_external", "inferred", "medium", "http-client-pattern", 0, true, block1, 0,
            dependent ? List.of("x") : List.of(), List.of("restTemplate"), looped ? List.of("loop:1") : List.of(), ev1);
    FactsArtifact.CallSiteRule second =
        RulesTestSupport.callSite(
            caller, repo, "calls", "resolved", null, null, 1, true, block2, 1,
            List.of(), dependent ? List.of("x") : List.of("repo"), looped ? List.of("loop:1") : List.of(), ev2);
    FactsArtifact facts =
        RulesTestSupport.facts(
            factsOf(List.of(function), List.of(), List.of(first, second), List.of(), List.of(), List.of()));
    return new Perf003Fixture(model, facts, caller, repo, ext);
  }

  @Test
  void perf003PositiveSequentialIndependentCalls() {
    Perf003Fixture fixture = perf003Fixture(false, false, false, false, true);
    RuleResult result = apply(new SequentialIndependentCallsRule(), fixture.model(), fixture.facts());
    assertThat(result.model().findings()).hasSize(1);
    ModelFinding finding = result.model().findings().get(0);
    assertThat(finding.ruleId()).isEqualTo("PERF-003");
    assertThat(finding.category()).isEqualTo("opportunity");
    assertThat(finding.confidence()).isEqualTo("medium");
    assertThat(finding.anchors().nodeKeys()).containsExactlyInAnyOrder(fixture.caller(), fixture.repo(), fixture.external());
    assertThat(finding.anchors().edgeKeys()).containsExactly("edge:calls:1", "edge:calls_external:1");
    assertThat(finding.evidenceIds()).containsExactly("ev-call-1", "ev-call-2");
  }

  @Test
  void perf003NegativeCases() {
    Perf003Fixture dependent = perf003Fixture(false, true, false, false, true);
    assertThat(apply(new SequentialIndependentCallsRule(), dependent.model(), dependent.facts()).model().findings()).isEmpty();

    Perf003Fixture transactional = perf003Fixture(true, false, false, false, true);
    assertThat(apply(new SequentialIndependentCallsRule(), transactional.model(), transactional.facts()).model().findings()).isEmpty();

    Perf003Fixture looped = perf003Fixture(false, false, true, false, true);
    assertThat(apply(new SequentialIndependentCallsRule(), looped.model(), looped.facts()).model().findings()).isEmpty();

    Perf003Fixture noRead = perf003Fixture(false, false, false, true, true);
    assertThat(apply(new SequentialIndependentCallsRule(), noRead.model(), noRead.facts()).model().findings()).isEmpty();

    Perf003Fixture differentBlock = perf003Fixture(false, false, false, false, false);
    assertThat(apply(new SequentialIndependentCallsRule(), differentBlock.model(), differentBlock.facts()).model().findings()).isEmpty();
  }

  // ---- PERF-004

  private record Perf004Fixture(ModelArtifact model, FactsArtifact facts, String endpoint, String handler, String repo, String table) {}

  private static Perf004Fixture perf004Fixture(
      boolean returnsCollection, List<String> paginationKinds, boolean withFlow, boolean withRead) {
    String endpoint = "endpoint:http:GET:/api/orders";
    String handler = "function:java:w.Controller#all()";
    String repo = "function:java:w.Repo#findAll()";
    String table = "table:postgres:public.orders";
    FactsArtifact.Evidence endpointEv = RulesTestSupport.codeEvidence("w/Controller.java", 10);
    FactsArtifact.Evidence readEv = RulesTestSupport.codeEvidence("w/Repo.java", 20);
    RulesTestSupport.ModelBuilder builder =
        new RulesTestSupport.ModelBuilder()
            .evidence("ev-endpoint", endpointEv)
            .evidence("ev-read", readEv)
            .node(endpoint, "endpoint", "GET /api/orders", null, null,
                Map.of("httpMethod", "GET", "path", "/api/orders"), List.of("ev-endpoint"))
            .node("type:java:w.Controller", "type", "Controller", null, "controller", List.of("ev-endpoint"))
            .node(handler, "function", "all", "type:java:w.Controller", null, List.of("ev-endpoint"))
            .node("type:java:w.Repo", "type", "Repo", null, "repository", List.of("ev-read"))
            .node(repo, "function", "findAll", "type:java:w.Repo", null, List.of("ev-read"))
            .node(table, "table", "orders", null, null, List.of("ev-read"))
            .edge("edge:handled_by:1", "handled_by", endpoint, handler, "direct", Map.of(), List.of("ev-endpoint"))
            .edge("edge:calls:1", "calls", handler, repo, "resolved", Map.of(), List.of("ev-read"));
    if (withRead) {
      builder.edge("edge:reads:1", "reads", repo, table, "inferred", Map.of(), List.of("ev-read"));
    }
    if (withFlow) {
      builder.flow(
          "flow:backend:1",
          endpoint,
          List.of(
              RulesTestSupport.step("s0", endpoint, null, 0, 0, true),
              RulesTestSupport.step("s1", handler, "edge:handled_by:1", 1, 0, true),
              RulesTestSupport.step("s2", repo, "edge:calls:1", 2, 0, true),
              RulesTestSupport.step("s3", table, withRead ? "edge:reads:1" : null, 3, 0, true)));
    }
    ModelArtifact model = builder.build();
    FactsArtifact.FunctionRule function =
        new FactsArtifact.FunctionRule(handler, returnsCollection ? "List<Order>" : "Order", returnsCollection, false, false, false);
    List<FactsArtifact.RepositoryQueryRule> queries = new ArrayList<>();
    if (withRead) {
      queries.add(new FactsArtifact.RepositoryQueryRule(repo, paginationKinds, false, false, readEv));
    }
    FactsArtifact facts =
        RulesTestSupport.facts(
            factsOf(List.of(function), List.of(), List.of(), List.of(), List.of(), queries));
    return new Perf004Fixture(model, facts, endpoint, handler, repo, table);
  }

  @Test
  void perf004PositiveUnpaginatedCollectionEndpoint() {
    Perf004Fixture fixture = perf004Fixture(true, List.of(), true, true);
    RuleResult result = apply(new UnpaginatedCollectionEndpointRule(), fixture.model(), fixture.facts());
    assertThat(result.model().findings()).hasSize(1);
    ModelFinding finding = result.model().findings().get(0);
    assertThat(finding.ruleId()).isEqualTo("PERF-004");
    assertThat(finding.category()).isEqualTo("risk_pattern");
    assertThat(finding.confidence()).isEqualTo("high");
    assertThat(finding.anchors().nodeKeys())
        .containsExactly(fixture.endpoint(), fixture.handler(), fixture.repo(), fixture.table());
    assertThat(finding.anchors().edgeKeys()).containsExactly("edge:handled_by:1", "edge:reads:1");
    assertThat(finding.anchors().flowKeys()).containsExactly("flow:backend:1");
    assertThat(finding.evidenceIds()).containsExactly("ev-endpoint", "ev-read");
  }

  @Test
  void perf004NegativeCasesAndPaginationKinds() {
    for (String kind : List.of("pageable", "page", "slice", "limit", "first", "top")) {
      Perf004Fixture paginated = perf004Fixture(true, List.of(kind), true, true);
      assertThat(
              apply(new UnpaginatedCollectionEndpointRule(), paginated.model(), paginated.facts())
                  .model()
                  .findings())
          .as("kind %s deve suprimir", kind)
          .isEmpty();
    }
    Perf004Fixture sortOnly = perf004Fixture(true, List.of("sort"), true, true);
    assertThat(apply(new UnpaginatedCollectionEndpointRule(), sortOnly.model(), sortOnly.facts()).model().findings())
        .hasSize(1);
    Perf004Fixture notCollection = perf004Fixture(false, List.of(), true, true);
    assertThat(apply(new UnpaginatedCollectionEndpointRule(), notCollection.model(), notCollection.facts()).model().findings())
        .isEmpty();
    Perf004Fixture noRead = perf004Fixture(true, List.of(), true, false);
    assertThat(apply(new UnpaginatedCollectionEndpointRule(), noRead.model(), noRead.facts()).model().findings())
        .isEmpty();
    Perf004Fixture noFlow = perf004Fixture(true, List.of(), false, true);
    assertThat(apply(new UnpaginatedCollectionEndpointRule(), noFlow.model(), noFlow.facts()).model().findings())
        .hasSize(1);
  }

  // ---- PERF-005

  private record Perf005Fixture(ModelArtifact model, FactsArtifact facts, String start, String mid, String external) {}

  private static Perf005Fixture perf005Fixture(
      boolean startTransactional,
      boolean midAsync,
      boolean asyncEdge,
      boolean unresolvedTarget,
      boolean autoInvocation,
      boolean inferredPath) {
    String start = "function:java:t.Service#start()";
    String mid = "function:java:t.Service#mid()";
    String sameOwnerCaller = "function:java:t.Service#caller()";
    String external = unresolvedTarget
        ? "unresolved:java:dynamic:0123456789abcdef"
        : "external_service:http:https://api.example.com";
    String owner = "type:java:t.Service";
    FactsArtifact.Evidence startEv = RulesTestSupport.codeEvidence("t/Service.java", 10);
    FactsArtifact.Evidence midEv = RulesTestSupport.codeEvidence("t/Service.java", 20);
    FactsArtifact.Evidence extEv = RulesTestSupport.codeEvidence("t/Service.java", 30);
    FactsArtifact.Evidence callSiteEv = RulesTestSupport.codeEvidence("t/Service.java", 31);
    RulesTestSupport.ModelBuilder builder =
        new RulesTestSupport.ModelBuilder()
            .evidence("ev-start", startEv)
            .evidence("ev-mid", midEv)
            .evidence("ev-ext", extEv)
            .evidence("ev-call-site", callSiteEv)
            .node(owner, "type", "Service", null, "service", List.of("ev-start"))
            .node(start, "function", "start", owner, null, List.of("ev-start"))
            .node(mid, "function", "mid", owner, null, List.of("ev-mid"))
            .node(external, unresolvedTarget ? "unresolved" : "external_service", "api.example.com", null, null, List.of("ev-ext"))
            .edge("edge:calls:1", "calls", start, mid, inferredPath ? "inferred" : "resolved",
                asyncEdge ? Map.of("mode", "async") : Map.of(), List.of("ev-mid"))
            .edge(
                unresolvedTarget ? "edge:calls_external:u" : "edge:calls_external:1",
                "calls_external",
                mid,
                external,
                unresolvedTarget ? "direct" : "inferred",
                Map.of(),
                List.of("ev-ext"));
    if (autoInvocation) {
      builder
          .node(sameOwnerCaller, "function", "caller", owner, null, List.of("ev-start"))
          .edge("edge:calls:auto", "calls", sameOwnerCaller, start, "resolved", Map.of(), List.of("ev-start"));
    }
    ModelArtifact model = builder.build();
    FactsArtifact.FunctionRule startFact =
        new FactsArtifact.FunctionRule(start, "void", false, startTransactional, false, false);
    FactsArtifact.FunctionRule midFact =
        new FactsArtifact.FunctionRule(mid, "String", false, false, false, midAsync);
    FactsArtifact.CallSiteRule externalSite =
        RulesTestSupport.callSite(
            mid,
            external,
            "calls_external",
            unresolvedTarget ? "direct" : "inferred",
            unresolvedTarget ? null : "medium",
            unresolvedTarget ? null : "http-client-pattern",
            0,
            true,
            "block:1234567890abcdef",
            0,
            List.of(),
            List.of(),
            List.of(),
            callSiteEv);
    FactsArtifact facts =
        RulesTestSupport.facts(
            factsOf(List.of(startFact, midFact), List.of(), List.of(externalSite), List.of(), List.of(), List.of()));
    return new Perf005Fixture(model, facts, start, mid, external);
  }

  @Test
  void perf005PositiveExternalCallInsideTransaction() {
    Perf005Fixture fixture = perf005Fixture(true, false, false, false, false, false);
    RuleResult result = apply(new ExternalCallInsideTransactionRule(), fixture.model(), fixture.facts());
    assertThat(result.model().findings()).hasSize(1);
    ModelFinding finding = result.model().findings().get(0);
    assertThat(finding.ruleId()).isEqualTo("PERF-005");
    assertThat(finding.category()).isEqualTo("risk_pattern");
    assertThat(finding.confidence()).isEqualTo("high");
    assertThat(finding.anchors().nodeKeys()).contains(fixture.start(), fixture.mid(), fixture.external());
    assertThat(finding.anchors().edgeKeys()).containsExactly("edge:calls:1", "edge:calls_external:1");
    assertThat(finding.evidenceIds()).contains("ev-call-site");
  }

  @Test
  void perf005NegativeCasesAsyncBoundaryAmbiguityAndLowConfidence() {
    Perf005Fixture notTransactional = perf005Fixture(false, false, false, false, false, false);
    assertThat(apply(new ExternalCallInsideTransactionRule(), notTransactional.model(), notTransactional.facts()).model().findings())
        .isEmpty();

    Perf005Fixture asyncEdge = perf005Fixture(true, false, true, false, false, false);
    assertThat(apply(new ExternalCallInsideTransactionRule(), asyncEdge.model(), asyncEdge.facts()).model().findings())
        .isEmpty();

    Perf005Fixture asyncTarget = perf005Fixture(true, true, false, false, false, false);
    assertThat(apply(new ExternalCallInsideTransactionRule(), asyncTarget.model(), asyncTarget.facts()).model().findings())
        .isEmpty();

    Perf005Fixture autoInvocation = perf005Fixture(true, false, false, false, true, false);
    ModelFinding medium = apply(new ExternalCallInsideTransactionRule(), autoInvocation.model(), autoInvocation.facts()).model().findings().get(0);
    assertThat(medium.confidence()).isEqualTo("medium");

    Perf005Fixture inferred = perf005Fixture(true, false, false, false, false, true);
    ModelFinding inferredFinding = apply(new ExternalCallInsideTransactionRule(), inferred.model(), inferred.facts()).model().findings().get(0);
    assertThat(inferredFinding.confidence()).isEqualTo("medium");

    Perf005Fixture unresolved = perf005Fixture(true, false, false, true, false, false);
    RuleResult low = apply(new ExternalCallInsideTransactionRule(), unresolved.model(), unresolved.facts());
    assertThat(low.model().findings()).isEmpty();
    assertThat(low.model().diagnostics())
        .anySatisfy(
            d -> {
              assertThat(d.code()).isEqualTo("RULE_LOW_CONFIDENCE");
              assertThat(d.details()).containsEntry("ruleId", "PERF-005").containsEntry("skipped", 1);
            });
  }
}
