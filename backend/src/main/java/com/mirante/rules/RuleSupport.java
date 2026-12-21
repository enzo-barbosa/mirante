package com.mirante.rules;

import com.mirante.model.ModelFinding;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/** Utilitários determinísticos de identidade, âncoras e templates dos achados. */
final class RuleSupport {

  private RuleSupport() {}

  static ModelFinding finding(
      RuleMetadata metadata,
      String confidence,
      String logicalAnchorKey,
      String title,
      String summary,
      ModelFinding.Anchors anchors,
      Collection<String> evidenceIds,
      List<String> assumptions,
      List<String> verification,
      ModelFinding.Recommendation recommendation,
      List<String> refutation,
      Map<String, Object> inputs) {
    List<String> normalizedEvidence = sortedUnique(evidenceIds);
    if (normalizedEvidence.isEmpty()) {
      throw new IllegalArgumentException("achado sem evidência");
    }
    ModelFinding.Anchors normalizedAnchors =
        new ModelFinding.Anchors(
            sortedUnique(anchors.nodeKeys()),
            sortedUnique(anchors.edgeKeys()),
            sortedUnique(anchors.flowKeys()));
    Map<String, Object> normalizedInputs = new TreeMap<>();
    if (inputs != null) normalizedInputs.putAll(inputs);
    return new ModelFinding(
        fingerprint(metadata.id(), logicalAnchorKey),
        metadata.id(),
        metadata.version(),
        metadata.category(),
        confidence,
        title,
        summary,
        normalizedAnchors,
        normalizedEvidence,
        List.copyOf(assumptions),
        List.copyOf(verification),
        recommendation,
        List.copyOf(refutation),
        normalizedInputs);
  }

  static String fingerprint(String ruleId, String logicalAnchorKey) {
    String canonical = ruleId + "\n" + (logicalAnchorKey == null ? "" : logicalAnchorKey);
    return "finding:" + ruleId + ":" + sha256Hex(canonical).substring(0, 24);
  }

  static List<String> sortedUnique(Collection<String> values) {
    TreeSet<String> sorted = new TreeSet<>();
    if (values != null) {
      for (String value : values) {
        if (value != null && !value.isBlank()) sorted.add(value);
      }
    }
    return List.copyOf(sorted);
  }

  static List<String> sortedDistinctList(Collection<String> values) {
    return sortedUnique(values);
  }

  static List<String> orderedDistinct(List<String> values) {
    List<String> result = new ArrayList<>();
    for (String value : values) {
      if (value != null && !value.isBlank() && !result.contains(value)) result.add(value);
    }
    return List.copyOf(result);
  }

  static TreeMap<String, Object> map(Object... pairs) {
    TreeMap<String, Object> map = new TreeMap<>();
    for (int i = 0; i + 1 < pairs.length; i += 2) {
      map.put(Objects.toString(pairs[i], ""), pairs[i + 1]);
    }
    return map;
  }

  static String names(List<String> names) {
    return String.join(", ", names);
  }

  static String sha256Hex(String text) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 indisponível", e);
    }
  }
}
