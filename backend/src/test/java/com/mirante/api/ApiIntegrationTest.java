package com.mirante.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.mirante.analysis.AnalysisPipelineService;
import com.mirante.analysis.PipelineResult;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.entity.AppUser;
import com.mirante.persistence.entity.Project;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.AnalysisRunRepository;
import com.mirante.persistence.repository.AppUserRepository;
import com.mirante.persistence.repository.ProjectRepository;
import com.mirante.persistence.repository.SnapshotRepository;
import com.mirante.rules.RuleRegistry;
import com.mirante.support.PostgresTestSupport;
import com.mirante.support.RuleFactsDemo;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ApiIntegrationTest {

  private static final String NODE_PLACE_SERVICE =
      "function:java:com.example.shop.service.OrderService#place(Order)";
  private static final String NODE_PLACE_IMPL =
      "function:java:com.example.shop.service.OrderServiceImpl#place(Order)";
  private static final String NODE_IMPL_TYPE =
      "type:java:com.example.shop.service.OrderServiceImpl";
  private static final String NODE_REPOSITORY_SAVE =
      "function:java:com.example.shop.repository.OrderRepository#save(Order)";
  private static final String NODE_CONTROLLER_CREATE =
      "function:java:com.example.shop.web.OrderController#create(OrderRequest)";
  private static final String NODE_ENDPOINT = "endpoint:http:POST:/api/orders";
  private static final String EVIDENCE_ORDER_SERVICE =
      "ev-ba515e65fa44c90c0ebf63be";
  private static final String EVIDENCE_ORDER_SERVICE_PATH =
      "src/main/java/com/example/shop/service/OrderServiceImpl.java";
  private static final List<String> FIXTURE_PATHS =
      List.of(
          "src/main/java/com/example/shop/web/OrderController.java",
          "src/main/java/com/example/shop/repository/OrderRepository.java",
          "src/main/java/com/example/shop/service/OrderServiceImpl.java",
          "src/main/java/com/example/shop/service/OrderService.java",
          "src/main/java/com/example/shop/domain/Order.java",
          "src/main/resources/db/migration/V1__init.sql",
          "pom.xml");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    PostgresTestSupport.register(registry);
  }

  @LocalServerPort private int port;

  private HttpClient http = HttpClient.newHttpClient();

  @Autowired AppUserRepository users;
  @Autowired ProjectRepository projects;
  @Autowired SnapshotRepository snapshots;
  @Autowired AnalysisRunRepository runs;
  @Autowired AnalysisPipelineService pipeline;
  @Autowired ArtifactStorage storage;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcClient jdbc;

  @TempDir Path tempDir;

  @Test
  void multiStackRunExposesCrossStackCoverageLayersAndE2eFlowsThroughApi() throws Exception {
    Seed seed = seed(false);
    PipelineResult result =
        pipeline.run(seed.runId(), multiBackendFactsJson(), frontendFactsJson());
    assertThat(result.success()).isTrue();

    JsonNode run = json(get("/api/runs/" + seed.runId()));
    assertThat(run.path("versions").path("correlationVersion").asString()).isEqualTo("2");
    assertThat(run.path("versions").path("flowBuilderVersion").asString()).isEqualTo("2");
    assertThat(run.path("versions").path("adapters").path("java-analyzer").asString())
        .isEqualTo("0.1.0");
    assertThat(run.path("versions").path("adapters").path("ts-analyzer").asString())
        .isEqualTo("0.1.0");
    assertThat(run.path("summary").path("nodes").asInt()).isEqualTo(23);
    assertThat(run.path("summary").path("edges").asInt()).isEqualTo(17);
    assertThat(run.path("summary").path("flows").asInt()).isEqualTo(5);
    JsonNode metrics = run.path("coverage").path("metrics");
    assertThat(metrics.path("worker.typescript.http_calls").asInt()).isEqualTo(5);
    assertThat(metrics.path("correlation.http_calls_linked").asInt()).isEqualTo(2);
    assertThat(metrics.path("correlation.http_calls_ambiguous").asInt()).isEqualTo(1);
    assertThat(metrics.path("correlation.http_calls_unlinked").asInt()).isEqualTo(2);

    JsonNode overview = json(get("/api/runs/" + seed.runId() + "/overview"));
    assertThat(overview.path("modules"))
        .anySatisfy(
            module ->
                assertThat(module.path("key").asString()).isEqualTo("module:frontend:shop-web"));
    assertThat(overview.path("byLayer").path("frontend.module").asInt()).isEqualTo(1);
    assertThat(overview.path("byLayer").path("frontend.ui").asInt()).isEqualTo(2);
    assertThat(overview.path("byLayer").path("frontend.hook").asInt()).isEqualTo(1);
    assertThat(overview.path("byLayer").path("frontend.other").asInt()).isEqualTo(1);
    assertThat(overview.path("byKind").path("ui_component").asInt()).isEqualTo(2);

    String orderCard = "ui_component:ts:frontend/src/components/OrderCard.tsx#OrderCard";
    JsonNode node = json(get("/api/runs/" + seed.runId() + "/node?key=" + encode(orderCard)));
    assertThat(node.path("layer").asString()).isEqualTo("frontend.ui");
    assertThat(node.path("language").asString()).isEqualTo("typescript");

    JsonNode flows = json(get("/api/runs/" + seed.runId() + "/flows"));
    assertThat(flows.path("total").asInt()).isEqualTo(5);
    String e2eKey = null;
    for (JsonNode item : flows.path("items")) {
      assertThat(item.path("builderVersion").asString()).isEqualTo("2");
      if ("e2e".equals(item.path("scope").asString())
          && "ui_component".equals(item.path("entryNode").path("kind").asString())) {
        e2eKey = item.path("key").asString();
      }
    }
    assertThat(e2eKey).isNotNull();
    JsonNode detail =
        json(get("/api/runs/" + seed.runId() + "/flows/detail?key=" + encode(e2eKey)));
    assertThat(detail.path("scope").asString()).isEqualTo("e2e");
    assertThat(detail.path("entryNode").path("layer").asString()).isEqualTo("frontend.ui");
    JsonNode steps = detail.path("steps");
    assertThat(steps.get(0).path("nodeKey").asString()).isEqualTo(orderCard);
    boolean unresolved = false;
    boolean httpEdge = false;
    for (JsonNode step : steps) {
      if ("unresolved".equals(step.path("node").path("kind").asString())) unresolved = true;
      JsonNode viaEdge = step.path("viaEdge");
      if (!viaEdge.isNull()
          && "http_calls".equals(viaEdge.path("kind").asString())
          && viaEdge.path("attributes").has("matchKind")) {
        httpEdge = true;
      }
    }
    assertThat(unresolved).isTrue();
    assertThat(httpEdge).isTrue();
  }

  @Test
  void findingsEndpointReturnsRuleEngineFindingsOrderedWithEvidence() throws Exception {
    Seed seed = seed(false);
    writeSnapshotLines(
        seed.snapshotId(),
        List.of(
            "src/main/java/com/example/rules/service/OrderService.java",
            "src/main/java/com/example/rules/web/OrderController.java",
            "src/main/java/com/example/rules/repository/OrderRepository.java",
            "src/main/java/com/example/rules/domain/Order.java",
            "src/main/resources/application.yml"));
    String factsJson = RuleFactsDemo.factsJson(tempDir.resolve("rule-facts.json"));
    assertThat(pipeline.run(seed.runId(), factsJson).success()).isTrue();

    JsonNode run = json(get("/api/runs/" + seed.runId()));
    assertThat(run.path("versions").path("rulesetVersion").asString())
        .isEqualTo(RuleRegistry.rulesetVersion());
    assertThat(run.path("summary").path("findings").asInt()).isEqualTo(6);
    assertThat(run.path("coverage").path("metrics").path("model.findings").asInt()).isEqualTo(6);
    assertThat(run.path("coverage").path("metrics").path("rules.evaluated").asInt()).isEqualTo(5);

    HttpResponse<String> response = get("/api/runs/" + seed.runId() + "/findings");
    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode payload = json(response);
    assertThat(payload.path("total").asInt()).isEqualTo(6);
    JsonNode items = payload.path("items");
    assertThat(items).hasSize(6);
    List<String> order = new ArrayList<>();
    List<String> ruleIds = new ArrayList<>();
    for (JsonNode item : items) {
      String ruleId = item.path("ruleId").asString();
      String key = item.path("key").asString();
      order.add(ruleId + "|" + key);
      ruleIds.add(ruleId);
      assertThat(item.path("ruleVersion").asString()).isEqualTo("1");
      assertThat(item.path("category").asString()).isIn("risk_pattern", "opportunity");
      assertThat(item.path("confidence").asString()).isIn("high", "medium");
      assertThat(item.path("title").asString()).isNotBlank();
      assertThat(item.path("summary").asString()).isNotBlank();
      assertThat(item.path("anchors").path("nodeKeys").isArray()).isTrue();
      assertThat(item.path("anchors").path("edgeKeys").isArray()).isTrue();
      assertThat(item.path("anchors").path("flowKeys").isArray()).isTrue();
      assertThat(item.path("evidenceIds")).isNotEmpty();
      for (JsonNode evidenceId : item.path("evidenceIds")) {
        assertThat(evidenceId.asString()).startsWith("ev-");
      }
      assertThat(item.path("assumptions").isArray()).isTrue();
      assertThat(item.path("verification")).isNotEmpty();
      assertThat(item.path("recommendation").path("action").asString()).isNotBlank();
      assertThat(item.path("recommendation").path("expectedBenefit").asString()).isNotBlank();
      assertThat(item.path("recommendation").path("risks").isArray()).isTrue();
      assertThat(item.path("refutation").isArray()).isTrue();
      assertThat(item.path("inputs").isObject()).isTrue();
    }
    assertThat(order).isSorted().doesNotHaveDuplicates();
    assertThat(ruleIds)
        .contains("PERF-001", "PERF-003", "PERF-004", "PERF-005")
        .doesNotContain("PERF-002");
    assertThat(ruleIds.stream().filter("PERF-001"::equals).count()).isEqualTo(3);

    String evidenceId = items.get(0).path("evidenceIds").get(0).asString();
    HttpResponse<String> snippetResponse =
        get("/api/runs/" + seed.runId() + "/evidence/" + encode(evidenceId) + "/snippet?maxLines=4");
    assertThat(snippetResponse.statusCode()).isEqualTo(200);
    JsonNode snippet = json(snippetResponse);
    assertThat(snippet.path("lines")).isNotEmpty();
    assertThat(snippet.path("lines").get(0).path("text").asString()).startsWith("linha ");
  }

  private void writeSnapshotLines(UUID snapshotId, List<String> paths) throws Exception {
    Path snapshotDir = storage.root().resolve("snapshots").resolve(snapshotId.toString());
    StringBuilder content = new StringBuilder();
    for (int line = 1; line <= 200; line++) {
      content.append("linha ").append(line).append('\n');
    }
    for (String relative : paths) {
      Path file = snapshotDir.resolve(relative);
      Files.createDirectories(file.getParent());
      Files.writeString(file, content.toString(), StandardCharsets.UTF_8);
    }
  }

  @Test
  void runOverviewNodeAndFindingsFollowTheContract() throws Exception {
    Seed seed = seedWithPipeline();

    HttpResponse<String> runResponse = get("/api/runs/" + seed.runId());
    assertThat(runResponse.statusCode()).isEqualTo(200);
    assertThat(runResponse.headers().firstValue("Content-Type").orElse(""))
        .startsWith("application/json");
    JsonNode run = json(runResponse);
    assertThat(run.path("runId").asString()).isEqualTo(seed.runId().toString());
    assertThat(run.path("status").asString()).isEqualTo("succeeded");
    assertThat(run.path("stage").asString()).isEqualTo("published");
    assertThat(run.path("progress").asInt()).isEqualTo(100);
    assertThat(run.path("versions").path("modelVersion").asString()).isEqualTo("v0");
    assertThat(run.path("versions").path("adapters").path("java-analyzer").asString())
        .isEqualTo("0.1.0");
    assertThat(run.path("versions").path("correlationVersion").asString()).isEqualTo("2");
    assertThat(run.path("versions").path("flowBuilderVersion").asString()).isEqualTo("2");
    assertThat(run.path("versions").path("rulesetVersion").asString()).isEqualTo(com.mirante.rules.RuleRegistry.rulesetVersion());
    assertThat(run.path("summary").path("nodes").asInt()).isEqualTo(14);
    assertThat(run.path("summary").path("edges").asInt()).isEqualTo(10);
    assertThat(run.path("summary").path("flows").asInt()).isEqualTo(1);
    assertThat(run.path("summary").path("flowSteps").asInt()).isEqualTo(8);
    assertThat(run.path("summary").path("truncatedFlows").asInt()).isZero();
    assertThat(run.path("summary").path("evidence").asInt()).isEqualTo(19);
    assertThat(run.path("summary").path("findings").asInt()).isZero();
    assertThat(run.path("coverage").path("metrics").path("model.nodes").asInt()).isEqualTo(14);
    assertThat(run.path("coverage").path("metrics").path("worker.java.call_sites").asInt())
        .isEqualTo(4);
    assertThat(
            run.path("coverage")
                .path("metrics")
                .path("correlation.interface_dispatch_edges")
                .asInt())
        .isEqualTo(1);

    HttpResponse<String> overviewResponse = get("/api/runs/" + seed.runId() + "/overview");
    assertThat(overviewResponse.statusCode()).isEqualTo(200);
    JsonNode overview = json(overviewResponse);
    assertThat(overview.path("modules")).hasSize(1);
    JsonNode module = overview.path("modules").get(0);
    assertThat(module.path("key").asString()).isEqualTo("module:maven:com.example:shop");
    assertThat(module.path("name").asString()).isEqualTo("shop");
    assertThat(module.path("qualifiedName").asString()).isEqualTo("com.example:shop");
    assertThat(module.path("totals").path("nodes").asInt()).isEqualTo(13);
    assertThat(module.path("totals").path("types").asInt()).isEqualTo(5);
    assertThat(module.path("totals").path("functions").asInt()).isEqualTo(4);
    assertThat(module.path("totals").path("endpoints").asInt()).isEqualTo(1);
    assertThat(module.path("totals").path("tables").asInt()).isEqualTo(1);
    assertThat(module.path("totals").path("externalServices").asInt()).isEqualTo(1);
    assertThat(module.path("totals").path("unresolved").asInt()).isEqualTo(1);
    assertThat(module.path("byKind").path("type").asInt()).isEqualTo(5);
    assertThat(module.path("byKind").path("function").asInt()).isEqualTo(4);
    assertThat(module.path("byLayer").path("backend.service").asInt()).isEqualTo(4);
    assertThat(module.path("byLayer").path("backend.repository").asInt()).isEqualTo(2);
    assertThat(module.path("byLayer").path("backend.controller").asInt()).isEqualTo(2);
    assertThat(overview.path("totals").path("nodes").asInt()).isEqualTo(14);
    assertThat(overview.path("totals").path("types").asInt()).isEqualTo(5);
    assertThat(overview.path("totals").path("functions").asInt()).isEqualTo(4);
    assertThat(overview.path("byKind").path("module").asInt()).isEqualTo(1);
    assertThat(overview.path("byKind").path("external_service").asInt()).isEqualTo(1);
    assertThat(overview.path("byLayer").path("backend.module").asInt()).isEqualTo(1);
    assertThat(overview.path("destinationsTruncated").asBoolean()).isFalse();
    assertThat(overview.path("destinations")).hasSize(2);
    JsonNode externalDestination = overview.path("destinations").get(0);
    assertThat(externalDestination.path("key").asString())
        .isEqualTo("external_service:http:https://payments.example.com");
    assertThat(externalDestination.path("kind").asString()).isEqualTo("external_service");
    assertThat(externalDestination.path("name").asString()).isEqualTo("payments.example.com");
    assertThat(externalDestination.path("layer").asString()).isEqualTo("external");
    JsonNode tableDestination = overview.path("destinations").get(1);
    assertThat(tableDestination.path("key").asString()).isEqualTo("table:postgres:public.orders");
    assertThat(tableDestination.path("kind").asString()).isEqualTo("table");
    assertThat(tableDestination.path("name").asString()).isEqualTo("orders");
    assertThat(tableDestination.path("layer").asString()).isEqualTo("backend.table");
    assertThat(overview.path("aggregatedEdgesTruncated").asBoolean()).isFalse();
    assertThat(overview.path("aggregatedEdges")).hasSize(3);
    JsonNode externalEdge = overview.path("aggregatedEdges").get(0);
    assertThat(externalEdge.path("fromKey").asString())
        .isEqualTo("module:maven:com.example:shop");
    assertThat(externalEdge.path("toKey").asString())
        .isEqualTo("external_service:http:https://payments.example.com");
    assertThat(externalEdge.path("kind").asString()).isEqualTo("calls_external");
    assertThat(externalEdge.path("count").asInt()).isEqualTo(1);
    JsonNode mapsToEdge = overview.path("aggregatedEdges").get(1);
    assertThat(mapsToEdge.path("toKey").asString()).isEqualTo("table:postgres:public.orders");
    assertThat(mapsToEdge.path("kind").asString()).isEqualTo("maps_to");
    assertThat(mapsToEdge.path("count").asInt()).isEqualTo(1);
    JsonNode writesEdge = overview.path("aggregatedEdges").get(2);
    assertThat(writesEdge.path("toKey").asString()).isEqualTo("table:postgres:public.orders");
    assertThat(writesEdge.path("kind").asString()).isEqualTo("writes");
    assertThat(writesEdge.path("count").asInt()).isEqualTo(1);

    HttpResponse<String> nodeResponse =
        get("/api/runs/" + seed.runId() + "/node?key=" + encode(NODE_PLACE_IMPL));
    assertThat(nodeResponse.statusCode()).isEqualTo(200);
    JsonNode node = json(nodeResponse);
    assertThat(node.path("key").asString()).isEqualTo(NODE_PLACE_IMPL);
    assertThat(node.path("kind").asString()).isEqualTo("function");
    assertThat(node.path("name").asString()).isEqualTo("place");
    assertThat(node.path("qualifiedName").asString())
        .isEqualTo("com.example.shop.service.OrderServiceImpl#place(Order)");
    assertThat(node.path("language").asString()).isEqualTo("java");
    assertThat(node.path("moduleKey").asString()).isEqualTo("module:maven:com.example:shop");
    assertThat(node.path("parentKey").asString()).isEqualTo(NODE_IMPL_TYPE);
    assertThat(node.path("layer").asString()).isEqualTo("backend.service");
    assertThat(node.path("derivation").asString()).isEqualTo("direct");
    assertThat(node.path("confidence").isNull()).isTrue();
    assertThat(node.path("metadata").path("signature").asString()).isEqualTo("place(Order)");
    assertThat(node.path("metadata").path("ownerKey").asString()).isEqualTo(NODE_IMPL_TYPE);
    assertThat(node.path("metadata").path("isStatic").asBoolean()).isFalse();
    assertThat(node.path("evidence")).hasSize(1);
    JsonNode evidence = node.path("evidence").get(0);
    assertThat(evidence.path("id").asString()).isEqualTo(EVIDENCE_ORDER_SERVICE);
    assertThat(evidence.path("path").asString()).isEqualTo(EVIDENCE_ORDER_SERVICE_PATH);
    assertThat(evidence.path("startLine").asInt()).isEqualTo(8);
    assertThat(evidence.path("startCol").asInt()).isEqualTo(1);
    assertThat(evidence.path("endLine").asInt()).isEqualTo(15);
    assertThat(evidence.path("endCol").asInt()).isEqualTo(5);
    assertThat(evidence.path("sourceType").asString()).isEqualTo("code");
    assertThat(evidence.path("producerType").asString()).isEqualTo("adapter");
    assertThat(evidence.path("producerId").asString()).isEqualTo("java-analyzer");
    assertThat(evidence.path("producerVersion").asString()).isEqualTo("0.1.0");
    assertThat(evidence.path("note").isNull()).isTrue();

    assertError(
        get("/api/runs/" + seed.runId() + "/node?key=" + encode("function:java:missing")),
        404,
        "NODE_NOT_FOUND");

    HttpResponse<String> findingsResponse = get("/api/runs/" + seed.runId() + "/findings");
    assertThat(findingsResponse.statusCode()).isEqualTo(200);
    JsonNode findings = json(findingsResponse);
    assertThat(findings.path("total").asInt()).isZero();
    assertThat(findings.path("items").isArray()).isTrue();
    assertThat(findings.path("items")).isEmpty();
  }

  @Test
  void moduleMapGroupsTypesSurroundingAndExpandsFunctionsWithLimits() throws Exception {
    Seed seed = seedWithPipeline();
    String base = "/api/runs/" + seed.runId() + "/module-map";
    String moduleKey = "module:maven:com.example:shop";

    HttpResponse<String> response = get(base + "?key=" + encode(moduleKey));
    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode map = json(response);
    assertThat(map.path("module").path("key").asString()).isEqualTo(moduleKey);
    assertThat(map.path("module").path("kind").asString()).isEqualTo("module");
    assertThat(map.path("module").path("name").asString()).isEqualTo("shop");
    assertThat(map.path("module").path("qualifiedName").asString())
        .isEqualTo("com.example:shop");
    assertThat(map.path("module").path("layer").asString()).isEqualTo("backend.module");

    assertThat(map.path("groups")).hasSize(4);
    JsonNode controllerGroup = map.path("groups").get(0);
    assertThat(controllerGroup.path("layer").asString()).isEqualTo("backend.controller");
    assertThat(controllerGroup.path("stereotype").asString()).isEqualTo("controller");
    assertThat(controllerGroup.path("count").asInt()).isEqualTo(1);
    assertThat(controllerGroup.path("truncated").asBoolean()).isFalse();
    assertThat(controllerGroup.path("nodes")).hasSize(1);
    assertThat(controllerGroup.path("nodes").get(0).path("key").asString())
        .isEqualTo("type:java:com.example.shop.web.OrderController");

    JsonNode entityGroup = map.path("groups").get(1);
    assertThat(entityGroup.path("layer").asString()).isEqualTo("backend.entity");
    assertThat(entityGroup.path("stereotype").asString()).isEqualTo("entity");
    assertThat(entityGroup.path("nodes").get(0).path("key").asString())
        .isEqualTo("type:java:com.example.shop.domain.Order");

    JsonNode repositoryGroup = map.path("groups").get(2);
    assertThat(repositoryGroup.path("layer").asString()).isEqualTo("backend.repository");
    assertThat(repositoryGroup.path("stereotype").asString()).isEqualTo("repository");
    assertThat(repositoryGroup.path("nodes").get(0).path("key").asString())
        .isEqualTo("type:java:com.example.shop.repository.OrderRepository");

    JsonNode serviceGroup = map.path("groups").get(3);
    assertThat(serviceGroup.path("layer").asString()).isEqualTo("backend.service");
    assertThat(serviceGroup.path("stereotype").asString()).isEqualTo("service");
    assertThat(serviceGroup.path("count").asInt()).isEqualTo(2);
    assertThat(serviceGroup.path("truncated").asBoolean()).isFalse();
    assertThat(serviceGroup.path("nodes")).hasSize(2);
    assertThat(serviceGroup.path("nodes").get(0).path("key").asString())
        .isEqualTo("type:java:com.example.shop.service.OrderService");
    assertThat(serviceGroup.path("nodes").get(1).path("key").asString())
        .isEqualTo(NODE_IMPL_TYPE);

    assertThat(map.path("surroundingTruncated").asBoolean()).isFalse();
    assertThat(map.path("surrounding")).hasSize(3);
    assertThat(map.path("surrounding").get(0).path("key").asString()).isEqualTo(NODE_ENDPOINT);
    assertThat(map.path("surrounding").get(1).path("key").asString())
        .isEqualTo("external_service:http:https://payments.example.com");
    assertThat(map.path("surrounding").get(2).path("key").asString())
        .isEqualTo("table:postgres:public.orders");
    assertThat(map.path("expandedFunctions").isNull()).isTrue();
    assertThat(map.path("edgesTruncated").asBoolean()).isFalse();
    assertThat(map.path("edges")).hasSize(3);
    assertThat(map.path("edges").get(0).path("kind").asString()).isEqualTo("maps_to");
    assertThat(map.path("edges").get(0).path("fromKey").asString())
        .isEqualTo("type:java:com.example.shop.domain.Order");
    assertThat(map.path("edges").get(0).path("toKey").asString())
        .isEqualTo("table:postgres:public.orders");
    assertThat(map.path("edges").get(1).path("kind").asString()).isEqualTo("implements");
    assertThat(map.path("edges").get(1).path("derivation").asString()).isEqualTo("resolved");
    assertThat(map.path("edges").get(2).path("kind").asString()).isEqualTo("depends_on");

    JsonNode limited = json(get(base + "?key=" + encode(moduleKey) + "&limit=1"));
    assertThat(limited.path("groups")).hasSize(4);
    assertThat(limited.path("groups").get(0).path("nodes")).hasSize(1);
    assertThat(limited.path("groups").get(0).path("truncated").asBoolean()).isFalse();
    JsonNode limitedService = limited.path("groups").get(3);
    assertThat(limitedService.path("count").asInt()).isEqualTo(2);
    assertThat(limitedService.path("truncated").asBoolean()).isTrue();
    assertThat(limitedService.path("nodes")).hasSize(1);
    assertThat(limited.path("surrounding")).hasSize(1);
    assertThat(limited.path("surroundingTruncated").asBoolean()).isTrue();
    assertThat(limited.path("edges")).hasSize(1);
    assertThat(limited.path("edges").get(0).path("kind").asString()).isEqualTo("maps_to");
    assertThat(limited.path("edgesTruncated").asBoolean()).isTrue();

    JsonNode expanded =
        json(get(base + "?key=" + encode(moduleKey) + "&expand=" + encode(NODE_IMPL_TYPE)));
    assertThat(expanded.path("expandedFunctions").path("typeKey").asString())
        .isEqualTo(NODE_IMPL_TYPE);
    assertThat(expanded.path("expandedFunctions").path("total").asInt()).isEqualTo(1);
    assertThat(expanded.path("expandedFunctions").path("truncated").asBoolean()).isFalse();
    assertThat(expanded.path("expandedFunctions").path("items")).hasSize(1);
    JsonNode expandedFunction = expanded.path("expandedFunctions").path("items").get(0);
    assertThat(expandedFunction.path("key").asString()).isEqualTo(NODE_PLACE_IMPL);
    assertThat(expandedFunction.path("kind").asString()).isEqualTo("function");
    assertThat(expandedFunction.path("name").asString()).isEqualTo("place");
    assertThat(expandedFunction.path("layer").asString()).isEqualTo("backend.service");
    assertThat(expanded.path("edgesTruncated").asBoolean()).isFalse();
    assertThat(expanded.path("edges")).hasSize(4);
    assertThat(expanded.path("edges").get(0).path("kind").asString()).isEqualTo("calls_external");
    assertThat(expanded.path("edges").get(0).path("fromKey").asString())
        .isEqualTo(NODE_PLACE_IMPL);
    assertThat(expanded.path("edges").get(0).path("toKey").asString())
        .isEqualTo("external_service:http:https://payments.example.com");
    assertThat(expanded.path("edges").get(0).path("derivation").asString())
        .isEqualTo("inferred");
    assertThat(expanded.path("edges").get(1).path("kind").asString()).isEqualTo("maps_to");
    assertThat(expanded.path("edges").get(2).path("kind").asString()).isEqualTo("implements");
    assertThat(expanded.path("edges").get(3).path("kind").asString()).isEqualTo("depends_on");

    JsonNode expandedLimited =
        json(get(base + "?key=" + encode(moduleKey) + "&expand=" + encode(NODE_IMPL_TYPE)
            + "&limit=1"));
    assertThat(expandedLimited.path("groups").get(3).path("truncated").asBoolean()).isTrue();
    assertThat(expandedLimited.path("edges")).hasSize(1);
    assertThat(expandedLimited.path("edges").get(0).path("kind").asString())
        .isEqualTo("calls_external");
    assertThat(expandedLimited.path("edgesTruncated").asBoolean()).isTrue();

    assertError(get(base), 400, "INVALID_PARAMETER");
    assertError(
        get(base + "?key=" + encode(moduleKey) + "&limit=0"), 400, "INVALID_PARAMETER");
    assertError(
        get(base + "?key=" + encode(moduleKey) + "&limit=201"), 400, "INVALID_PARAMETER");
    assertError(
        get(base + "?key=" + encode(moduleKey) + "&limit=abc"), 400, "INVALID_PARAMETER");
    assertError(
        get(base + "?key=" + encode(moduleKey) + "&expand="), 400, "INVALID_PARAMETER");
    assertError(
        get(base + "?key=" + encode("module:maven:missing")), 404, "MODULE_NOT_FOUND");
    assertError(get(base + "?key=" + encode(NODE_IMPL_TYPE)), 404, "MODULE_NOT_FOUND");
    assertError(
        get(base + "?key=" + encode(moduleKey) + "&expand=" + encode("type:java:missing")),
        404,
        "NODE_NOT_FOUND");
    assertError(
        get(base + "?key=" + encode(moduleKey) + "&expand=" + encode(NODE_ENDPOINT)),
        404,
        "NODE_NOT_FOUND");
  }

  @Test
  void neighborsSupportDirectionKindLimitAndTruncation() throws Exception {
    Seed seed = seedWithPipeline();

    HttpResponse<String> bothResponse =
        get("/api/runs/" + seed.runId() + "/neighbors?key=" + encode(NODE_PLACE_SERVICE));
    assertThat(bothResponse.statusCode()).isEqualTo(200);
    JsonNode both = json(bothResponse);
    assertThat(both.path("nodeKey").asString()).isEqualTo(NODE_PLACE_SERVICE);
    assertThat(both.path("direction").asString()).isEqualTo("both");
    assertThat(both.path("kind").isNull()).isTrue();
    assertThat(both.path("limit").asInt()).isEqualTo(50);
    assertThat(both.path("truncated").asBoolean()).isFalse();
    assertThat(both.path("items")).hasSize(2);
    JsonNode outItem = itemWithDirection(both.path("items"), "out");
    JsonNode inItem = itemWithDirection(both.path("items"), "in");
    assertThat(outItem.path("neighbor").path("key").asString()).isEqualTo(NODE_PLACE_IMPL);
    assertThat(outItem.path("neighbor").path("name").asString()).isEqualTo("place");
    assertThat(outItem.path("neighbor").path("layer").asString()).isEqualTo("backend.service");
    JsonNode outEdge = outItem.path("edge");
    assertThat(outEdge.path("key").asString()).startsWith("edge:calls:dispatch:");
    assertThat(outEdge.path("kind").asString()).isEqualTo("calls");
    assertThat(outEdge.path("fromKey").asString()).isEqualTo(NODE_PLACE_SERVICE);
    assertThat(outEdge.path("toKey").asString()).isEqualTo(NODE_PLACE_IMPL);
    assertThat(outEdge.path("discriminator").asString()).isEqualTo("interface-dispatch");
    assertThat(outEdge.path("derivation").asString()).isEqualTo("inferred");
    assertThat(outEdge.path("confidence").asString()).isEqualTo("medium");
    assertThat(outEdge.path("heuristicId").asString()).isEqualTo("interface-dispatch");
    assertThat(outEdge.path("heuristicVersion").asString()).isEqualTo("1");
    assertThat(outEdge.path("attributes").path("dispatch").asString()).isEqualTo("interface");
    assertThat(outEdge.path("evidenceIds")).isNotEmpty();
    assertThat(inItem.path("neighbor").path("key").asString())
        .isEqualTo(NODE_CONTROLLER_CREATE);
    assertThat(inItem.path("edge").path("fromKey").asString())
        .isEqualTo(NODE_CONTROLLER_CREATE);
    assertThat(inItem.path("edge").path("toKey").asString()).isEqualTo(NODE_PLACE_SERVICE);
    assertThat(inItem.path("edge").path("derivation").asString()).isEqualTo("resolved");
    assertThat(inItem.path("edge").path("attributes").path("dispatch").asString())
        .isEqualTo("interface");
    assertThat(inItem.path("edge").path("evidenceIds")).isNotEmpty();

    JsonNode outOnly =
        json(get("/api/runs/" + seed.runId() + "/neighbors?key=" + encode(NODE_PLACE_SERVICE)
            + "&direction=out"));
    assertThat(outOnly.path("items")).hasSize(1);
    assertThat(outOnly.path("items").get(0).path("direction").asString()).isEqualTo("out");
    assertThat(outOnly.path("items").get(0).path("neighbor").path("key").asString())
        .isEqualTo(NODE_PLACE_IMPL);

    JsonNode inOnly =
        json(get("/api/runs/" + seed.runId() + "/neighbors?key=" + encode(NODE_PLACE_SERVICE)
            + "&direction=in"));
    assertThat(inOnly.path("items")).hasSize(1);
    assertThat(inOnly.path("items").get(0).path("direction").asString()).isEqualTo("in");
    assertThat(inOnly.path("items").get(0).path("neighbor").path("key").asString())
        .isEqualTo(NODE_CONTROLLER_CREATE);

    JsonNode filtered =
        json(get("/api/runs/" + seed.runId() + "/neighbors?key=" + encode(NODE_IMPL_TYPE)
            + "&kind=depends_on"));
    assertThat(filtered.path("kind").asString()).isEqualTo("depends_on");
    assertThat(filtered.path("items")).hasSize(1);
    assertThat(filtered.path("items").get(0).path("neighbor").path("key").asString())
        .isEqualTo("type:java:com.example.shop.repository.OrderRepository");
    assertThat(filtered.path("items").get(0).path("edge").path("attributes").path("mechanism")
        .asString()).isEqualTo("injection");

    JsonNode limited =
        json(get("/api/runs/" + seed.runId() + "/neighbors?key=" + encode(NODE_IMPL_TYPE)
            + "&limit=1"));
    assertThat(limited.path("limit").asInt()).isEqualTo(1);
    assertThat(limited.path("truncated").asBoolean()).isTrue();
    assertThat(limited.path("items")).hasSize(1);

    JsonNode whole =
        json(get("/api/runs/" + seed.runId() + "/neighbors?key=" + encode(NODE_IMPL_TYPE)
            + "&limit=2"));
    assertThat(whole.path("truncated").asBoolean()).isFalse();
    assertThat(whole.path("items")).hasSize(2);

    assertError(
        get("/api/runs/" + seed.runId() + "/neighbors?key=" + encode(NODE_PLACE_SERVICE)
            + "&direction=sideways"),
        400,
        "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + seed.runId() + "/neighbors?key=" + encode(NODE_PLACE_SERVICE)
            + "&limit=0"),
        400,
        "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + seed.runId() + "/neighbors?key=" + encode(NODE_PLACE_SERVICE)
            + "&limit=201"),
        400,
        "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + seed.runId() + "/neighbors?key=" + encode("function:java:missing")),
        404,
        "NODE_NOT_FOUND");
  }

  @Test
  void flowsListAndDetailIncludeNodeAndViaEdgeSummaries() throws Exception {
    Seed seed = seedWithPipeline();

    HttpResponse<String> listResponse = get("/api/runs/" + seed.runId() + "/flows");
    assertThat(listResponse.statusCode()).isEqualTo(200);
    JsonNode flows = json(listResponse);
    assertThat(flows.path("total").asInt()).isEqualTo(1);
    assertThat(flows.path("items")).hasSize(1);
    JsonNode flow = flows.path("items").get(0);
    String flowKey = flow.path("key").asString();
    assertThat(flowKey).startsWith("flow:backend:");
    assertThat(flow.path("entryNodeKey").asString()).isEqualTo(NODE_ENDPOINT);
    assertThat(flow.path("scope").asString()).isEqualTo("backend");
    assertThat(flow.path("builderVersion").asString()).isEqualTo("2");
    assertThat(flow.path("truncated").asBoolean()).isFalse();
    assertThat(flow.path("stepCount").asInt()).isEqualTo(8);
    assertThat(flow.path("entryNode").path("key").asString()).isEqualTo(NODE_ENDPOINT);
    assertThat(flow.path("entryNode").path("kind").asString()).isEqualTo("endpoint");
    assertThat(flow.path("entryNode").path("layer").asString()).isEqualTo("backend.endpoint");

    HttpResponse<String> detailResponse =
        get("/api/runs/" + seed.runId() + "/flows/detail?key=" + encode(flowKey));
    assertThat(detailResponse.statusCode()).isEqualTo(200);
    JsonNode detail = json(detailResponse);
    assertThat(detail.path("key").asString()).isEqualTo(flowKey);
    assertThat(detail.path("entryNodeKey").asString()).isEqualTo(NODE_ENDPOINT);
    assertThat(detail.path("scope").asString()).isEqualTo("backend");
    assertThat(detail.path("builderVersion").asString()).isEqualTo("2");
    assertThat(detail.path("truncated").asBoolean()).isFalse();
    assertThat(detail.path("stepCount").asInt()).isEqualTo(8);
    assertThat(detail.path("entryNode").path("key").asString()).isEqualTo(NODE_ENDPOINT);
    assertThat(detail.path("steps")).hasSize(8);

    JsonNode root = detail.path("steps").get(0);
    assertThat(root.path("stepKey").asString()).isEqualTo("s0");
    assertThat(root.path("parentStepKey").isNull()).isTrue();
    assertThat(root.path("nodeKey").asString()).isEqualTo(NODE_ENDPOINT);
    assertThat(root.path("viaEdgeKey").isNull()).isTrue();
    assertThat(root.path("depth").asInt()).isZero();
    assertThat(root.path("branchIndex").asInt()).isZero();
    assertThat(root.has("isPrimary")).isTrue();
    assertThat(root.path("isPrimary").asBoolean()).isTrue();
    assertThat(root.path("cycleTargetStepKey").isNull()).isTrue();
    assertThat(root.path("node").path("key").asString()).isEqualTo(NODE_ENDPOINT);
    assertThat(root.path("viaEdge").isNull()).isTrue();

    JsonNode dispatchStep = detail.path("steps").get(3);
    assertThat(dispatchStep.path("stepKey").asString()).isEqualTo("s3");
    assertThat(dispatchStep.path("parentStepKey").asString()).isEqualTo("s2");
    assertThat(dispatchStep.path("nodeKey").asString()).isEqualTo(NODE_PLACE_IMPL);
    assertThat(dispatchStep.path("viaEdgeKey").asString()).startsWith("edge:calls:dispatch:");
    assertThat(dispatchStep.path("isPrimary").asBoolean()).isTrue();
    assertThat(dispatchStep.path("node").path("key").asString()).isEqualTo(NODE_PLACE_IMPL);
    assertThat(dispatchStep.path("node").path("name").asString()).isEqualTo("place");
    assertThat(dispatchStep.path("viaEdge").path("kind").asString()).isEqualTo("calls");
    assertThat(dispatchStep.path("viaEdge").path("fromKey").asString())
        .isEqualTo(NODE_PLACE_SERVICE);
    assertThat(dispatchStep.path("viaEdge").path("toKey").asString())
        .isEqualTo(NODE_PLACE_IMPL);
    assertThat(dispatchStep.path("viaEdge").path("discriminator").asString())
        .isEqualTo("interface-dispatch");
    assertThat(dispatchStep.path("viaEdge").path("derivation").asString()).isEqualTo("inferred");
    assertThat(dispatchStep.path("viaEdge").path("attributes").path("dispatch").asString())
        .isEqualTo("interface");

    JsonNode persistStep = detail.path("steps").get(4);
    assertThat(persistStep.path("stepKey").asString()).isEqualTo("s4");
    assertThat(persistStep.path("viaEdge").path("kind").asString()).isEqualTo("calls");
    assertThat(persistStep.path("viaEdge").path("attributes").path("mode").asString())
        .isEqualTo("sync");
    assertThat(persistStep.path("viaEdge").path("attributes").path("dispatch").asString())
        .isEqualTo("proxy");

    JsonNode branchStep = detail.path("steps").get(6);
    assertThat(branchStep.path("stepKey").asString()).isEqualTo("s6");
    assertThat(branchStep.path("parentStepKey").asString()).isEqualTo("s3");
    assertThat(branchStep.path("branchIndex").asInt()).isEqualTo(1);
    assertThat(branchStep.path("isPrimary").asBoolean()).isFalse();
    assertThat(branchStep.path("node").path("key").asString())
        .isEqualTo("unresolved:java:dynamic:0123456789abcdef");
    assertThat(branchStep.path("viaEdge").path("kind").asString()).isEqualTo("calls");
    JsonNode externalStep = detail.path("steps").get(7);
    assertThat(externalStep.path("branchIndex").asInt()).isEqualTo(2);
    assertThat(externalStep.path("isPrimary").asBoolean()).isFalse();
    assertThat(externalStep.path("viaEdge").path("kind").asString())
        .isEqualTo("calls_external");
    assertThat(externalStep.path("viaEdge").path("attributes").path("protocol").asString())
        .isEqualTo("https");
    assertThat(externalStep.path("viaEdge").path("attributes").path("httpMethod").asString())
        .isEqualTo("POST");

    assertError(
        get("/api/runs/" + seed.runId() + "/flows/detail?key=" + encode("flow:backend:missing")),
        404,
        "FLOW_NOT_FOUND");
    assertError(
        get("/api/runs/" + seed.runId() + "/flows/detail"), 400, "INVALID_PARAMETER");
  }

  @Test
  void searchEscapesWildcardsOrdersStablyAndValidatesLimits() throws Exception {
    Seed seed = seedWithPipeline();

    JsonNode placed =
        json(get("/api/runs/" + seed.runId() + "/search?q=" + encode("  place  ")));
    assertThat(placed.path("q").asString()).isEqualTo("place");
    assertThat(placed.path("limit").asInt()).isEqualTo(20);
    assertThat(placed.path("truncated").asBoolean()).isFalse();
    assertThat(placed.path("items")).hasSize(2);
    assertThat(placed.path("items").get(0).path("key").asString()).isEqualTo(NODE_PLACE_SERVICE);
    assertThat(placed.path("items").get(0).path("name").asString()).isEqualTo("place");
    assertThat(placed.path("items").get(0).path("kind").asString()).isEqualTo("function");
    assertThat(placed.path("items").get(0).path("layer").asString()).isEqualTo("backend.service");
    assertThat(placed.path("items").get(0).path("qualifiedName").asString())
        .isEqualTo("com.example.shop.service.OrderService#place(Order)");
    assertThat(placed.path("items").get(1).path("key").asString()).isEqualTo(NODE_PLACE_IMPL);

    JsonNode external =
        json(get("/api/runs/" + seed.runId() + "/search?q=" + encode("payments.example.com")));
    assertThat(external.path("items")).hasSize(1);
    assertThat(external.path("items").get(0).path("key").asString())
        .isEqualTo("external_service:http:https://payments.example.com");
    assertThat(external.path("items").get(0).path("kind").asString())
        .isEqualTo("external_service");

    JsonNode percent =
        json(get("/api/runs/" + seed.runId() + "/search?q=" + encode("%%")));
    assertThat(percent.path("items")).isEmpty();
    JsonNode underscore =
        json(get("/api/runs/" + seed.runId() + "/search?q=" + encode("__")));
    assertThat(underscore.path("items")).isEmpty();

    JsonNode limited =
        json(get("/api/runs/" + seed.runId() + "/search?q=place&limit=1"));
    assertThat(limited.path("limit").asInt()).isEqualTo(1);
    assertThat(limited.path("truncated").asBoolean()).isTrue();
    assertThat(limited.path("items")).hasSize(1);

    assertError(
        get("/api/runs/" + seed.runId() + "/search?q=" + encode(" a ")),
        400,
        "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + seed.runId() + "/search?q=" + encode("a".repeat(101))),
        400,
        "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + seed.runId() + "/search?q=place&limit=0"),
        400,
        "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + seed.runId() + "/search?q=place&limit=101"),
        400,
        "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + seed.runId() + "/search?q=place&limit=abc"),
        400,
        "INVALID_PARAMETER");
  }

  @Test
  void snippetReturnsContextLinesAndValidatesLimits() throws Exception {
    Seed seed = seedWithPipeline();

    HttpResponse<String> response =
        get("/api/runs/" + seed.runId() + "/evidence/" + EVIDENCE_ORDER_SERVICE + "/snippet");
    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode snippet = json(response);
    assertThat(snippet.path("evidenceId").asString()).isEqualTo(EVIDENCE_ORDER_SERVICE);
    assertThat(snippet.path("path").asString()).isEqualTo(EVIDENCE_ORDER_SERVICE_PATH);
    assertThat(snippet.path("startLine").asInt()).isEqualTo(8);
    assertThat(snippet.path("startCol").asInt()).isEqualTo(1);
    assertThat(snippet.path("endLine").asInt()).isEqualTo(15);
    assertThat(snippet.path("endCol").asInt()).isEqualTo(5);
    assertThat(snippet.path("contextLines").asInt()).isEqualTo(3);
    assertThat(snippet.path("maxLines").asInt()).isEqualTo(80);
    assertThat(snippet.path("fromLine").asInt()).isEqualTo(5);
    assertThat(snippet.path("toLine").asInt()).isEqualTo(18);
    assertThat(snippet.path("truncated").asBoolean()).isFalse();
    assertThat(snippet.path("lines")).hasSize(14);
    assertThat(snippet.path("lines").get(0).path("line").asInt()).isEqualTo(5);
    assertThat(snippet.path("lines").get(0).path("text").asString()).isEqualTo("linha 5");
    assertThat(snippet.path("lines").get(3).path("line").asInt()).isEqualTo(8);
    assertThat(snippet.path("lines").get(3).path("text").asString()).isEqualTo("linha 8");
    assertThat(snippet.path("lines").get(13).path("line").asInt()).isEqualTo(18);
    assertThat(response.body()).doesNotContain(storage.root().toString());

    JsonNode capped =
        json(get("/api/runs/" + seed.runId() + "/evidence/" + EVIDENCE_ORDER_SERVICE
            + "/snippet?contextLines=1&maxLines=4"));
    assertThat(capped.path("fromLine").asInt()).isEqualTo(8);
    assertThat(capped.path("toLine").asInt()).isEqualTo(11);
    assertThat(capped.path("truncated").asBoolean()).isTrue();
    assertThat(capped.path("lines")).hasSize(4);
    assertThat(capped.path("lines").get(0).path("line").asInt()).isEqualTo(8);

    assertError(
        get("/api/runs/" + seed.runId() + "/evidence/" + EVIDENCE_ORDER_SERVICE
            + "/snippet?contextLines=21"),
        400,
        "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + seed.runId() + "/evidence/" + EVIDENCE_ORDER_SERVICE
            + "/snippet?contextLines=-1"),
        400,
        "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + seed.runId() + "/evidence/" + EVIDENCE_ORDER_SERVICE
            + "/snippet?maxLines=0"),
        400,
        "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + seed.runId() + "/evidence/" + EVIDENCE_ORDER_SERVICE
            + "/snippet?maxLines=201"),
        400,
        "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + seed.runId() + "/evidence/ev-missing/snippet"),
        404,
        "EVIDENCE_NOT_FOUND");
  }

  @Test
  void snippetRejectsEscapingMissingInvalidUtf8AndOversizedSources() throws Exception {
    Seed seed = seedWithPipeline();
    Path snapshotDir =
        storage.root().resolve("snapshots").resolve(seed.snapshotId().toString());
    Path sourceFile = snapshotDir.resolve(EVIDENCE_ORDER_SERVICE_PATH);
    Path outsideFile = storage.root().resolve("snapshots").resolve("outside.txt");
    Files.writeString(outsideFile, "SEGREDO");

    updateEvidencePath(seed.runId(), "../outside.txt");
    HttpResponse<String> traversal =
        get("/api/runs/" + seed.runId() + "/evidence/" + EVIDENCE_ORDER_SERVICE + "/snippet");
    assertError(traversal, 404, "EVIDENCE_SOURCE_NOT_FOUND");
    assertThat(traversal.body()).doesNotContain("SEGREDO").doesNotContain("outside.txt");

    updateEvidencePath(seed.runId(), outsideFile.toAbsolutePath().toString());
    assertError(
        get("/api/runs/" + seed.runId() + "/evidence/" + EVIDENCE_ORDER_SERVICE + "/snippet"),
        404,
        "EVIDENCE_SOURCE_NOT_FOUND");

    updateEvidencePath(seed.runId(), EVIDENCE_ORDER_SERVICE_PATH);
    Files.write(sourceFile, new byte[] {(byte) 0xC3, 0x28});
    assertError(
        get("/api/runs/" + seed.runId() + "/evidence/" + EVIDENCE_ORDER_SERVICE + "/snippet"),
        404,
        "EVIDENCE_SOURCE_NOT_FOUND");

    Files.write(sourceFile, new byte[1024 * 1024 + 1]);
    assertError(
        get("/api/runs/" + seed.runId() + "/evidence/" + EVIDENCE_ORDER_SERVICE + "/snippet"),
        404,
        "EVIDENCE_SOURCE_NOT_FOUND");

    Files.delete(sourceFile);
    assertError(
        get("/api/runs/" + seed.runId() + "/evidence/" + EVIDENCE_ORDER_SERVICE + "/snippet"),
        404,
        "EVIDENCE_SOURCE_NOT_FOUND");

    Files.writeString(sourceFile, fixtureLines());
    jdbc.sql("UPDATE snapshot SET root_path = :root WHERE id = :snapshotId")
        .param("root", "../outside")
        .param("snapshotId", seed.snapshotId())
        .update();
    assertError(
        get("/api/runs/" + seed.runId() + "/evidence/" + EVIDENCE_ORDER_SERVICE + "/snippet"),
        404,
        "EVIDENCE_SOURCE_NOT_FOUND");
  }

  @Test
  void nonSucceededRunsAndInvalidInputsUseTheStableErrorEnvelope() throws Exception {
    Seed queued = seed(false);
    assertError(get("/api/runs/" + queued.runId()), 409, "RUN_NOT_SUCCEEDED");
    assertError(get("/api/runs/" + queued.runId() + "/flows"), 409, "RUN_NOT_SUCCEEDED");
    assertError(
        get("/api/runs/" + queued.runId() + "/module-map?key="
            + encode("module:maven:com.example:shop")),
        409,
        "RUN_NOT_SUCCEEDED");
    assertError(
        get("/api/runs/" + queued.runId() + "/node?key=" + encode(NODE_ENDPOINT)),
        409,
        "RUN_NOT_SUCCEEDED");
    assertError(
        get("/api/runs/" + queued.runId() + "/findings"), 409, "RUN_NOT_SUCCEEDED");

    Seed failed = seed(false);
    PipelineResult failedResult = pipeline.run(failed.runId(), "{}");
    assertThat(failedResult.success()).isFalse();
    assertThat(failedResult.errorCode()).isEqualTo("FACTS_INVALID");
    assertError(
        get("/api/runs/" + failed.runId() + "/overview"), 409, "RUN_NOT_SUCCEEDED");
    assertError(
        get("/api/runs/" + failed.runId() + "/module-map?key="
            + encode("module:maven:com.example:shop")),
        409,
        "RUN_NOT_SUCCEEDED");

    UUID missing = UUID.randomUUID();
    assertError(get("/api/runs/" + missing), 404, "RUN_NOT_FOUND");
    assertError(get("/api/runs/" + missing + "/overview"), 404, "RUN_NOT_FOUND");
    assertError(
        get("/api/runs/" + missing + "/module-map?key="
            + encode("module:maven:com.example:shop")),
        404,
        "RUN_NOT_FOUND");
    assertError(
        get("/api/runs/" + missing + "/node?key=" + encode(NODE_ENDPOINT)),
        404,
        "RUN_NOT_FOUND");
    assertError(get("/api/runs/" + missing + "/findings"), 404, "RUN_NOT_FOUND");

    assertError(get("/api/runs/not-a-uuid"), 400, "INVALID_PARAMETER");

    Seed succeeded = seedWithPipeline();
    assertError(
        get("/api/runs/" + succeeded.runId() + "/node"), 400, "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + succeeded.runId() + "/module-map"), 400, "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + succeeded.runId() + "/search"), 400, "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + succeeded.runId() + "/neighbors?key=" + encode(NODE_ENDPOINT)
            + "&kind="),
        400,
        "INVALID_PARAMETER");
    assertError(
        get("/api/runs/" + succeeded.runId() + "/neighbors?key=" + encode(NODE_ENDPOINT)
            + "&direction=BOTH"),
        400,
        "INVALID_PARAMETER");
  }

  private Seed seedWithPipeline() throws Exception {
    Seed seed = seed(true);
    return seed;
  }

  private Seed seed(boolean runPipeline) throws Exception {
    Instant now = Instant.now();
    UUID userId = UUID.randomUUID();
    UUID projectId = UUID.randomUUID();
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    String email = "owner-" + userId + "@example.com";
    users.save(new AppUser(userId, email, "Owner", "local:" + email, now));
    projects.save(new Project(projectId, userId, "Shop", now));
    snapshots.save(
        new Snapshot(
            snapshotId,
            projectId,
            "zip",
            "fixture:shop",
            "content-" + snapshotId,
            "hash-" + snapshotId,
            "ready",
            "snapshots/" + snapshotId,
            now,
            now));
    runs.save(new AnalysisRun(runId, snapshotId, now));
    writeSnapshotFiles(snapshotId);
    if (runPipeline) {
      PipelineResult result = pipeline.run(runId, fixtureFactsJson());
      assertThat(result.success()).isTrue();
    }
    this.http = login(email, "Owner");
    return new Seed(projectId, snapshotId, runId);
  }

  private HttpClient login(String email, String displayName) throws Exception {
    CookieManager cookies = new CookieManager();
    cookies.setCookiePolicy(CookiePolicy.ACCEPT_ALL);
    HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
    String body =
        objectMapper.writeValueAsString(
            Map.of("email", email, "displayName", displayName));
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/local-login"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
    HttpResponse<String> response =
        client.send(request, HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).isEqualTo(200);
    return client;
  }

  private void writeSnapshotFiles(UUID snapshotId) throws Exception {
    Path snapshotDir = storage.root().resolve("snapshots").resolve(snapshotId.toString());
    String content = fixtureLines();
    for (String relative : FIXTURE_PATHS) {
      Path file = snapshotDir.resolve(relative);
      Files.createDirectories(file.getParent());
      Files.writeString(file, content, StandardCharsets.UTF_8);
    }
  }

  private static String fixtureLines() {
    StringBuilder out = new StringBuilder();
    for (int line = 1; line <= 20; line++) {
      out.append("linha ").append(line).append('\n');
    }
    return out.toString();
  }

  private static String fixtureFactsJson() throws Exception {
    return Files.readString(
        Path.of("src/test/resources/fixtures/facts/backend-fixture.json"),
        StandardCharsets.UTF_8);
  }

  private static String multiBackendFactsJson() throws Exception {
    return Files.readString(
        Path.of("src/test/resources/fixtures/facts/backend-multi-fixture.json"),
        StandardCharsets.UTF_8);
  }

  private static String frontendFactsJson() throws Exception {
    return Files.readString(
        Path.of("src/test/resources/fixtures/facts/frontend-fixture.json"),
        StandardCharsets.UTF_8);
  }

  private void updateEvidencePath(UUID runId, String path) {
    jdbc.sql(
            """
            UPDATE evidence SET path = :path
            WHERE run_id = :runId AND evidence_key = :key
            """)
        .param("path", path)
        .param("runId", runId)
        .param("key", EVIDENCE_ORDER_SERVICE)
        .update();
  }

  private HttpResponse<String> get(String path) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Accept", "application/json")
            .GET()
            .build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode json(HttpResponse<String> response) throws Exception {
    return objectMapper.readTree(response.body());
  }

  private void assertError(HttpResponse<String> response, int status, String code)
      throws Exception {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type").orElse(""))
        .startsWith("application/json");
    JsonNode body = json(response);
    assertThat(body.size()).isEqualTo(1);
    JsonNode error = body.path("error");
    assertThat(error.size()).isEqualTo(2);
    assertThat(error.path("code").asString()).isEqualTo(code);
    assertThat(error.path("message").asString()).isNotBlank();
    assertThat(response.body())
        .doesNotContain("Exception")
        .doesNotContain("SELECT ")
        .doesNotContain("stack_trace")
        .doesNotContain("at com.")
        .doesNotContain(storage.root().toString());
  }

  private static JsonNode itemWithDirection(JsonNode items, String direction) {
    List<JsonNode> matches = new ArrayList<>();
    for (JsonNode item : items) {
      if (direction.equals(item.path("direction").asString())) matches.add(item);
    }
    assertThat(matches).hasSize(1);
    return matches.get(0);
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private record Seed(UUID projectId, UUID snapshotId, UUID runId) {}
}
