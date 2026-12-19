package com.mirante.worker.java;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mirante.worker.java.facts.EdgeFact;
import com.mirante.worker.java.facts.FactsArtifact;
import com.mirante.worker.java.facts.NodeFact;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

final class TestFixtures {

  static final ObjectMapper MAPPER = new ObjectMapper();

  private TestFixtures() {}

  static Path path(String name) {
    return Path.of("src", "test", "resources", "fixtures", name);
  }

  static FactsArtifact extract(String name) {
    return FactsExtractor.extract(path(name));
  }

  static JsonNode json(FactsArtifact artifact) {
    try {
      return MAPPER.readTree(FactsJson.toJson(artifact));
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  static Map<String, NodeFact> nodes(FactsArtifact artifact) {
    Map<String, NodeFact> result = new TreeMap<>();
    for (NodeFact node : artifact.nodes()) result.put(node.key(), node);
    return result;
  }

  static Map<String, EdgeFact> edges(FactsArtifact artifact) {
    Map<String, EdgeFact> result = new TreeMap<>();
    for (EdgeFact edge : artifact.edges()) result.put(edge.key(), edge);
    return result;
  }
}
