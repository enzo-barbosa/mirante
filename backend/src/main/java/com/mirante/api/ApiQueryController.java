package com.mirante.api;

import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints HTTP de consulta do modelo persistido e status do run (F2d/F3d), autenticados/owner-only desde F3a. */
@RestController
@RequestMapping("/api/runs/{runId}")
public class ApiQueryController {

  private final ApiQueryService service;

  public ApiQueryController(ApiQueryService service) {
    this.service = service;
  }

  @GetMapping
  public ApiDtos.RunSummary run(@PathVariable UUID runId) {
    return service.run(runId);
  }

  @GetMapping("/status")
  public ApiDtos.RunStatusView status(@PathVariable UUID runId) {
    return service.runStatus(runId);
  }

  @GetMapping("/overview")
  public ApiDtos.Overview overview(@PathVariable UUID runId) {
    return service.overview(runId);
  }

  @GetMapping("/module-map")
  public ApiDtos.ModuleMap moduleMap(
      @PathVariable UUID runId,
      @RequestParam(name = "key") String key,
      @RequestParam(name = "expand", required = false) String expand,
      @RequestParam(name = "limit", defaultValue = "50") int limit) {
    return service.moduleMap(runId, key, expand, limit);
  }

  @GetMapping("/node")
  public ApiDtos.NodeDetail node(
      @PathVariable UUID runId, @RequestParam(name = "key") String key) {
    return service.node(runId, key);
  }

  @GetMapping("/neighbors")
  public ApiDtos.Neighbors neighbors(
      @PathVariable UUID runId,
      @RequestParam(name = "key") String key,
      @RequestParam(name = "direction", defaultValue = "both") String direction,
      @RequestParam(name = "kind", required = false) String kind,
      @RequestParam(name = "limit", defaultValue = "50") int limit) {
    return service.neighbors(runId, key, direction, kind, limit);
  }

  @GetMapping("/flows")
  public ApiDtos.Flows flows(@PathVariable UUID runId) {
    return service.flows(runId);
  }

  @GetMapping("/flows/detail")
  public ApiDtos.FlowDetail flowDetail(
      @PathVariable UUID runId, @RequestParam(name = "key") String key) {
    return service.flowDetail(runId, key);
  }

  @GetMapping("/search")
  public ApiDtos.SearchResult search(
      @PathVariable UUID runId,
      @RequestParam(name = "q") String q,
      @RequestParam(name = "limit", defaultValue = "20") int limit) {
    return service.search(runId, q, limit);
  }

  @GetMapping("/evidence/{evidenceId}/snippet")
  public ApiDtos.Snippet snippet(
      @PathVariable UUID runId,
      @PathVariable String evidenceId,
      @RequestParam(name = "contextLines", defaultValue = "3") int contextLines,
      @RequestParam(name = "maxLines", defaultValue = "80") int maxLines) {
    return service.snippet(runId, evidenceId, contextLines, maxLines);
  }

  @GetMapping("/findings")
  public ApiDtos.Findings findings(@PathVariable UUID runId) {
    return service.findings(runId);
  }
}
