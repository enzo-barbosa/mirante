package com.mirante.worker.java;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.mirante.worker.java.facts.FactsArtifact;

/** Serialização JSON determinística do artefato de fatos (sem nulls, chaves de mapa ordenadas). */
public final class FactsJson {

  private static final ObjectMapper MAPPER =
      new ObjectMapper()
          .setSerializationInclusion(JsonInclude.Include.NON_NULL)
          .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

  private FactsJson() {}

  public static String toJson(FactsArtifact artifact) {
    try {
      return MAPPER.writeValueAsString(artifact) + "\n";
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Falha ao serializar facts", e);
    }
  }
}
