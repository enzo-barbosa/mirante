package com.mirante.worker.java;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mirante.worker.java.facts.FactsArtifact;
import com.mirante.worker.java.facts.KeyFactory;
import com.mirante.worker.java.facts.RuleFacts;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class RuleFactsDemoTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String SERVICE = "com.example.rules.service.OrderService";
  private static final String REPOSITORY = "com.example.rules.repository.OrderRepository";
  private static final String CONTROLLER = "com.example.rules.web.OrderController";
  private static final String ORDER = "com.example.rules.domain.Order";

  private final FactsArtifact artifact = TestFixtures.extract("rule-facts-demo");
  private final RuleFacts ruleFacts = artifact.ruleFacts();

  @Test
  void validatesSchemaDeterminismAndGoldenRuleFacts() throws Exception {
    assertThat(SchemaValidator.facts().validate(TestFixtures.json(artifact))).isEmpty();
    assertThat(FactsJson.toJson(TestFixtures.extract("rule-facts-demo")))
        .isEqualTo(FactsJson.toJson(artifact));
    assertThat(artifact.diagnostics()).isEmpty();

    JsonNode actual = TestFixtures.json(artifact).path("ruleFacts");
    Path goldenPath = Path.of("src/test/resources/golden/rule-facts-demo.ruleFacts.json");
    assertThat(goldenPath).exists();
    JsonNode golden = MAPPER.readTree(Files.readString(goldenPath));
    assertThat(actual).isEqualTo(golden);

    ObjectNode invalidKind = (ObjectNode) actual.deepCopy();
    ((ObjectNode) invalidKind.withArray("loops").get(0)).put("kind", "bogus");
    assertThat(SchemaValidator.facts().validate(withRuleFacts(invalidKind)))
        .anyMatch(error -> error.contains("fora do enum"));

    ObjectNode invalidInferred = (ObjectNode) actual.deepCopy();
    ObjectNode inferred = null;
    for (JsonNode site : invalidInferred.withArray("callSites")) {
      if ("inferred".equals(site.path("derivation").asText())) {
        inferred = (ObjectNode) site;
        break;
      }
    }
    assertThat(inferred).isNotNull();
    inferred.remove("heuristicVersion");
    assertThat(SchemaValidator.facts().validate(withRuleFacts(invalidInferred)))
        .anyMatch(error -> error.contains("heuristicVersion"));
  }

  @Test
  void extractsFunctionReturnCollectionTransactionalReadOnlyAndAsyncSignals() {
    assertThat(function(CONTROLLER, "all", "").returnsCollection()).isTrue();
    assertThat(function(CONTROLLER, "one", "Long").returnsCollection()).isFalse();
    assertThat(function(CONTROLLER, "page", "Pageable").returnType()).isEqualTo("Page<Order>");
    assertThat(function(CONTROLLER, "page", "Pageable").returnsCollection()).isTrue();

    RuleFacts.FunctionFact readOnly = function(SERVICE, "readOnlyList", "");
    assertThat(readOnly.transactional()).isTrue();
    assertThat(readOnly.readOnly()).isTrue();
    assertThat(readOnly.returnsCollection()).isTrue();

    RuleFacts.FunctionFact classLevel = function("com.example.rules.service.ReportingService", "list", "");
    assertThat(classLevel.transactional()).isTrue();
    assertThat(classLevel.readOnly()).isTrue();
    RuleFacts.FunctionFact overridden =
        function("com.example.rules.service.ReportingService", "write", "");
    assertThat(overridden.transactional()).isTrue();
    assertThat(overridden.readOnly()).isFalse();

    RuleFacts.FunctionFact async = function(SERVICE, "asyncJob", "");
    assertThat(async.async()).isTrue();
    assertThat(async.returnType()).isEqualTo("CompletableFuture<String>");
    assertThat(async.returnsCollection()).isFalse();

    RuleFacts.FunctionFact syncOrder = function(SERVICE, "syncOrder", "Long");
    assertThat(syncOrder.transactional()).isTrue();
    assertThat(syncOrder.readOnly()).isFalse();

    assertThat(ruleFacts.functions())
        .noneMatch(f -> f.functionKey().contains("#Order("))
        .noneMatch(f -> f.functionKey().contains("#OrderService("));
  }

  @Test
  void extractsLoopsKindsCollectionIterationAndDeterministicIds() {
    assertThat(ruleFacts.loops()).extracting(RuleFacts.LoopFact::id).isSorted().doesNotHaveDuplicates();
    for (RuleFacts.LoopFact loop : ruleFacts.loops()) {
      assertThat(loop.id()).startsWith("loop:");
      assertThat(loop.evidence().sourceType()).isEqualTo("code");
      assertThat(loop.evidence().path()).startsWith("src/main/java/");
    }

    RuleFacts.LoopFact queryLoop = loop(SERVICE, "queryInLoop", "foreach");
    assertThat(queryLoop.iteratesCollection()).isTrue();
    assertThat(loop(SERVICE, "headerQuery", "foreach").iteratesCollection()).isTrue();
    assertThat(loop(SERVICE, "lazyAccess", "foreach").iteratesCollection()).isTrue();
    assertThat(loop(SERVICE, "streamQuery", "stream").iteratesCollection()).isTrue();
    assertThat(loop(SERVICE, "indexed", "for").iteratesCollection()).isTrue();
    assertThat(loop(SERVICE, "drain", "while").iteratesCollection()).isTrue();
    assertThat(loop(SERVICE, "doWhile", "do").iteratesCollection()).isFalse();
    assertThat(
            ruleFacts.loops().stream()
                .filter(l -> l.functionKey().equals(functionKey(SERVICE, "lambdaAccess", "List<Order>")))
                .filter(l -> l.kind().equals("foreach_call"))
                .count())
        .isEqualTo(2);
    assertThat(queryLoop.functionKey()).isEqualTo(functionKey(SERVICE, "queryInLoop", "List<Long>"));
  }

  @Test
  void extractsCallSitesOrderStandaloneSymbolsLoopsAndNoLiterals() throws Exception {
    Map<String, List<RuleFacts.CallSiteFact>> byCaller =
        ruleFacts.callSites().stream()
            .collect(Collectors.groupingBy(RuleFacts.CallSiteFact::callerKey, TreeMap::new, Collectors.toList()));
    for (List<RuleFacts.CallSiteFact> sites : byCaller.values()) {
      assertThat(sites).extracting(RuleFacts.CallSiteFact::order).isSorted();
      assertThat(sites).extracting(RuleFacts.CallSiteFact::blockId).allMatch(id -> id.startsWith("block:"));
    }

    String sequential =
        functionKey(SERVICE, "sequential", "");
    List<RuleFacts.CallSiteFact> sequentialSites = byCaller.get(sequential);
    assertThat(sequentialSites).hasSize(2);
    assertThat(sequentialSites).extracting(RuleFacts.CallSiteFact::order).containsExactly(0, 1);
    assertThat(sequentialSites).extracting(RuleFacts.CallSiteFact::statementIndex).containsExactly(0, 1);
    assertThat(sequentialSites)
        .extracting(RuleFacts.CallSiteFact::standalone)
        .containsOnly(true);
    assertThat(sequentialSites.get(0).blockId()).isEqualTo(sequentialSites.get(1).blockId());
    assertThat(sequentialSites)
        .allSatisfy(
            site -> {
              assertThat(site.usedSymbols()).containsExactly("orderRepository");
              assertThat(site.usedSymbols()).noneMatch(value -> value.contains("NEW") || value.contains("OLD"));
              assertThat(site.loopIds()).isEmpty();
            });

    RuleFacts.CallSiteFact assigned =
        singleSite(byCaller.get(functionKey(SERVICE, "assigned", "")), "findByStatus");
    assertThat(assigned.standalone()).isTrue();
    assertThat(assigned.assignedSymbols()).containsExactly("orders");
    assertThat(assigned.usedSymbols()).containsExactly("orderRepository");

    RuleFacts.CallSiteFact nested =
        singleSite(byCaller.get(functionKey(SERVICE, "nestedReturn", "Long")), "findById");
    assertThat(nested.standalone()).isFalse();
    assertThat(nested.assignedSymbols()).isEmpty();
    assertThat(nested.usedSymbols()).contains("orderRepository", "id");

    RuleFacts.CallSiteFact queryInLoop =
        singleSite(byCaller.get(functionKey(SERVICE, "queryInLoop", "List<Long>")), "findById");
    RuleFacts.LoopFact queryLoop = loop(SERVICE, "queryInLoop", "foreach");
    assertThat(queryInLoop.loopIds()).containsExactly(queryLoop.id());
    assertThat(queryInLoop.usedSymbols()).contains("orderRepository", "id");

    RuleFacts.CallSiteFact header =
        singleSite(byCaller.get(functionKey(SERVICE, "headerQuery", "")), "findAll");
    assertThat(header.loopIds()).isEmpty();

    RuleFacts.CallSiteFact streamSite =
        singleSite(byCaller.get(functionKey(SERVICE, "streamQuery", "List<Long>")), "findById");
    RuleFacts.LoopFact streamLoop = loop(SERVICE, "streamQuery", "stream");
    assertThat(streamSite.loopIds()).containsExactly(streamLoop.id());

    RuleFacts.CallSiteFact external =
        byCaller.get(functionKey(SERVICE, "syncOrder", "Long")).stream()
            .filter(site -> site.edgeKind().equals("calls_external"))
            .findFirst()
            .orElseThrow();
    assertThat(external.targetKey()).isEqualTo("external_service:http:https://api.example.com");
    assertThat(external.derivation()).isEqualTo("inferred");
    assertThat(external.confidence()).isEqualTo("medium");
    assertThat(external.heuristicId()).isEqualTo("http-client-pattern");
    assertThat(external.heuristicVersion()).isEqualTo("1");
    assertThat(external.usedSymbols()).contains("restTemplate");

    RuleFacts.CallSiteFact helper =
        singleSite(byCaller.get(functionKey(SERVICE, "callsHelper", "")), "helper");
    assertThat(helper.usedSymbols()).isEmpty();
    assertThat(helper.targetKey()).contains("#helper(String)");

    for (RuleFacts.CallSiteFact site : ruleFacts.callSites()) {
      assertThat(site.evidence().sourceType()).isEqualTo("code");
      if ("inferred".equals(site.derivation())) {
        assertThat(site.confidence()).isNotBlank();
        assertThat(site.heuristicId()).isNotBlank();
        assertThat(site.heuristicVersion()).isNotBlank();
      } else {
        assertThat(site.confidence()).isNull();
        assertThat(site.heuristicId()).isNull();
        assertThat(site.heuristicVersion()).isNull();
      }
    }

    String ruleFactsJson = MAPPER.writeValueAsString(ruleFacts);
    for (String literal :
        List.of(
            "NEW",
            "OLD",
            "PENDING",
            "ASSIGNED",
            "WRITE",
            "segredo-literal",
            "nao-armazenar-segredo",
            "done-literal",
            "/sync",
            "super-secret-token",
            "db-secret-password",
            "secret-db",
            "secret-feature")) {
      assertThat(ruleFactsJson).doesNotContain(literal);
    }
  }

  @Test
  void extractsJpaAssociationsDefaultsExplicitFetchAndAccessesInLoops() {
    Map<String, RuleFacts.AssociationFact> associations =
        ruleFacts.associations().stream()
            .collect(Collectors.toMap(RuleFacts.AssociationFact::fieldName, a -> a));
    assertThat(associations).containsOnlyKeys("items", "tags", "customer", "invoice");

    RuleFacts.AssociationFact items = associations.get("items");
    assertThat(items.ownerTypeKey()).isEqualTo(KeyFactory.typeKey(ORDER));
    assertThat(items.ownerType()).isEqualTo(ORDER);
    assertThat(items.relation()).isEqualTo("OneToMany");
    assertThat(items.fetch()).isEqualTo("LAZY");
    assertThat(items.fetchExplicit()).isFalse();
    assertThat(items.targetType()).isEqualTo("OrderItem");

    assertThat(associations.get("tags").relation()).isEqualTo("ManyToMany");
    assertThat(associations.get("tags").fetch()).isEqualTo("LAZY");
    assertThat(associations.get("tags").fetchExplicit()).isFalse();
    assertThat(associations.get("tags").targetType()).isEqualTo("Tag");

    assertThat(associations.get("customer").relation()).isEqualTo("ManyToOne");
    assertThat(associations.get("customer").fetch()).isEqualTo("EAGER");
    assertThat(associations.get("customer").fetchExplicit()).isFalse();
    assertThat(associations.get("customer").targetType()).isEqualTo("Customer");

    assertThat(associations.get("invoice").relation()).isEqualTo("OneToOne");
    assertThat(associations.get("invoice").fetch()).isEqualTo("LAZY");
    assertThat(associations.get("invoice").fetchExplicit()).isTrue();
    assertThat(associations.get("invoice").targetType()).isEqualTo("Invoice");

    List<RuleFacts.AssociationAccessFact> accesses = ruleFacts.associationAccesses();
    RuleFacts.AssociationAccessFact lazyAccess = access(accesses, SERVICE, "lazyAccess", "items");
    RuleFacts.LoopFact lazyLoop = loop(SERVICE, "lazyAccess", "foreach");
    assertThat(lazyAccess.fetch()).isEqualTo("LAZY");
    assertThat(lazyAccess.loopIds()).containsExactly(lazyLoop.id());

    RuleFacts.AssociationAccessFact fieldAccess = access(accesses, SERVICE, "fieldAccess", "customer");
    RuleFacts.LoopFact fieldLoop = loop(SERVICE, "fieldAccess", "foreach");
    assertThat(fieldAccess.fetch()).isEqualTo("EAGER");
    assertThat(fieldAccess.loopIds()).containsExactly(fieldLoop.id());

    RuleFacts.AssociationAccessFact lambdaAccess = access(accesses, SERVICE, "lambdaAccess", "items");
    assertThat(lambdaAccess.loopIds()).hasSize(1);
    RuleFacts.LoopFact lambdaLoop =
        ruleFacts.loops().stream()
            .filter(l -> l.id().equals(lambdaAccess.loopIds().get(0)))
            .findFirst()
            .orElseThrow();
    assertThat(lambdaLoop.kind()).isEqualTo("foreach_call");
    assertThat(lambdaLoop.functionKey()).contains("#lambdaAccess(");

    RuleFacts.AssociationAccessFact untypedAccess =
        access(accesses, SERVICE, "lambdaAccessUntyped", "items");
    assertThat(untypedAccess.fetch()).isEqualTo("LAZY");
    assertThat(untypedAccess.loopIds()).hasSize(1);
    RuleFacts.LoopFact untypedLoop =
        ruleFacts.loops().stream()
            .filter(l -> l.id().equals(untypedAccess.loopIds().get(0)))
            .findFirst()
            .orElseThrow();
    assertThat(untypedLoop.kind()).isEqualTo("stream");

    RuleFacts.AssociationAccessFact outside =
        accesses.stream()
            .filter(a -> a.functionKey().contains("#accessOutside("))
            .filter(a -> a.associationName().equals("items"))
            .findFirst()
            .orElseThrow();
    assertThat(outside.loopIds()).isEmpty();
  }

  @Test
  void extractsRepositoryQueryPaginationJoinFetchAndEntityGraph() {
    Map<String, RuleFacts.RepositoryQueryFact> queries =
        ruleFacts.repositoryQueries().stream()
            .collect(Collectors.toMap(f -> f.functionKey().substring(f.functionKey().indexOf('#') + 1), f -> f));
    assertThat(queries.get("findByStatus(String)").paginationKinds()).isEmpty();
    assertThat(queries.get("findByStatus(String)").joinFetch()).isFalse();
    assertThat(queries.get("findByStatus(String)").entityGraph()).isFalse();

    assertThat(queries.get("findPage(Pageable)").paginationKinds())
        .containsExactly("pageable", "page");
    assertThat(queries.get("findSlice(Pageable)").paginationKinds())
        .containsExactly("pageable", "slice");
    assertThat(queries.get("findWithGraph(Sort)").paginationKinds()).containsExactly("sort");
    assertThat(queries.get("findWithGraph(Sort)").entityGraph()).isTrue();
    assertThat(queries.get("findWithGraph(Sort)").joinFetch()).isFalse();
    assertThat(queries.get("findLimited()").paginationKinds()).containsExactly("limit");
    assertThat(queries.get("findTop5ByStatus(String)").paginationKinds()).containsExactly("top");
    assertThat(queries.get("findFirstByStatus(String)").paginationKinds()).containsExactly("first");

    RuleFacts.RepositoryQueryFact withItems = queries.get("findWithItems(Long)");
    assertThat(withItems.joinFetch()).isTrue();
    assertThat(withItems.entityGraph()).isFalse();
    assertThat(withItems.paginationKinds()).isEmpty();
    assertThat(withItems.evidence().path())
        .isEqualTo("src/main/java/com/example/rules/repository/OrderRepository.java");

    assertThat(queries).containsKey("findAll()");
    assertThat(ruleFacts.repositoryQueries())
        .extracting(RuleFacts.RepositoryQueryFact::functionKey)
        .doesNotHaveDuplicates();
  }

  @Test
  void extractsSafeOpenInViewConfigAndExcludesOtherConfigAndSecrets() {
    assertThat(ruleFacts.config()).hasSize(1);
    RuleFacts.ConfigFact config = ruleFacts.config().get(0);
    assertThat(config.key()).isEqualTo("spring.jpa.open-in-view");
    assertThat(config.value()).isEqualTo("true");
    assertThat(config.evidence().sourceType()).isEqualTo("config");
    assertThat(config.evidence().path()).isEqualTo("src/main/resources/application.yml");
    assertThat(config.evidence().startLine()).isEqualTo(3);

    String factsJson = FactsJson.toJson(artifact);
    for (String secret :
        List.of(
            "super-secret-token",
            "db-secret-password",
            "secret-db",
            "secret-feature",
            "spring.datasource",
            "api-key",
            "ignored.feature")) {
      assertThat(factsJson).doesNotContain(secret);
    }
  }

  private JsonNode withRuleFacts(JsonNode ruleFacts) {
    ObjectNode root = (ObjectNode) TestFixtures.json(artifact).deepCopy();
    root.set("ruleFacts", ruleFacts);
    return root;
  }

  private RuleFacts.FunctionFact function(String owner, String name, String params) {
    String key = functionKey(owner, name, params);
    return ruleFacts.functions().stream()
        .filter(f -> f.functionKey().equals(key))
        .findFirst()
        .orElseThrow(() -> new AssertionError("função ausente: " + key));
  }

  private RuleFacts.LoopFact loop(String owner, String name, String kind) {
    String prefix = "function:java:" + owner + "#" + name + "(";
    return ruleFacts.loops().stream()
        .filter(l -> l.functionKey().startsWith(prefix))
        .filter(l -> l.kind().equals(kind))
        .findFirst()
        .orElseThrow(() -> new AssertionError("loop ausente: " + name + "/" + kind));
  }

  private static RuleFacts.CallSiteFact singleSite(
      List<RuleFacts.CallSiteFact> sites, String targetSuffix) {
    return sites.stream()
        .filter(site -> site.targetKey().contains("#" + targetSuffix + "("))
        .findFirst()
        .orElseThrow(() -> new AssertionError("call site ausente: " + targetSuffix));
  }

  private static RuleFacts.AssociationAccessFact access(
      List<RuleFacts.AssociationAccessFact> accesses, String owner, String method, String association) {
    String prefix = "function:java:" + owner + "#" + method + "(";
    return accesses.stream()
        .filter(a -> a.functionKey().startsWith(prefix))
        .filter(a -> a.associationName().equals(association))
        .findFirst()
        .orElseThrow(() -> new AssertionError("acesso ausente: " + method + "/" + association));
  }

  private static String functionKey(String owner, String name, String params) {
    return KeyFactory.functionKey(owner, name, params);
  }
}
