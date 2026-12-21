package com.mirante.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;

/** Achado determinístico do modelo canônico (contracts/schemas/model/v0/model.schema.json). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModelFinding(
    String key,
    String ruleId,
    String ruleVersion,
    String category,
    String confidence,
    String title,
    String summary,
    Anchors anchors,
    List<String> evidenceIds,
    List<String> assumptions,
    List<String> verification,
    Recommendation recommendation,
    List<String> refutation,
    Map<String, Object> inputs) {

  public record Anchors(List<String> nodeKeys, List<String> edgeKeys, List<String> flowKeys) {}

  public record Recommendation(String action, String expectedBenefit, List<String> risks) {}
}
