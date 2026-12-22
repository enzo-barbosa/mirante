package com.mirante.ai;

import java.util.List;

/** Artefato separado do modelo v0: afirmações interpretativas ancoradas em evidências do contexto. */
public record Explanation(
    String schemaVersion,
    String kind,
    String targetKey,
    String status,
    List<Claim> claims,
    List<String> gaps,
    String fallback,
    ModelInfo model,
    String promptVersion,
    ContextManifest contextManifest) {

  public static final String SCHEMA_VERSION = "v0";
  public static final String STATUS_ANSWERED = "answered";
  public static final String STATUS_INSUFFICIENT_EVIDENCE = "insufficient_evidence";
  public static final String FALLBACK_NO_EVIDENCE = "não há evidência na análise";
  public static final String PROMPT_VERSION = "v1";

  public Explanation {
    claims = claims == null ? List.of() : List.copyOf(claims);
    gaps = gaps == null ? List.of() : List.copyOf(gaps);
  }

  public record Claim(String text, List<Citation> citations) {
    public Claim {
      citations = citations == null ? List.of() : List.copyOf(citations);
    }
  }

  public record Citation(String evidenceId, String quote) {}

  public record ModelInfo(String provider, String modelId) {}
}
