package com.mirante.ai;

import com.mirante.model.ModelFinding;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Resultado de uma ferramenta: resposta limitada para o modelo e dados para o contexto/validação. */
public record AiToolOutcome(
    Map<String, Object> response,
    List<AiContext.ContextNode> nodes,
    List<AiContext.ContextEdge> edges,
    List<AiContext.ContextFlow> flows,
    List<ModelFinding> findings,
    List<AiContext.ContextEvidence> evidence,
    int redactions,
    boolean truncated,
    List<String> gaps) {

  public AiToolOutcome {
    response = response == null ? Map.of() : response;
    nodes = nodes == null ? List.of() : List.copyOf(nodes);
    edges = edges == null ? List.of() : List.copyOf(edges);
    flows = flows == null ? List.of() : List.copyOf(flows);
    findings = findings == null ? List.of() : List.copyOf(findings);
    evidence = evidence == null ? List.of() : List.copyOf(evidence);
    gaps = gaps == null ? List.of() : List.copyOf(gaps);
  }

  public static AiToolOutcome error(String code, String message) {
    Map<String, Object> error = new LinkedHashMap<>();
    error.put("code", code);
    error.put("message", message == null ? "Falha na ferramenta" : message);
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("error", error);
    return new AiToolOutcome(response, List.of(), List.of(), List.of(), List.of(), List.of(), 0, false, List.of());
  }
}
