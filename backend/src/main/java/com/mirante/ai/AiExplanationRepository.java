package com.mirante.ai;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/** Cache persistido de `Explanation` por run/alvo/modelo/prompt/contexto (V5). */
@Repository
public class AiExplanationRepository {

  private final JdbcClient jdbc;
  private final ObjectMapper objectMapper;

  public AiExplanationRepository(JdbcClient jdbc, ObjectMapper objectMapper) {
    this.jdbc = jdbc;
    this.objectMapper = objectMapper;
  }

  public Optional<Explanation> find(
      UUID runId,
      String kind,
      String targetKey,
      String provider,
      String modelId,
      String promptVersion,
      String contextVersion) {
    String sql =
        """
        SELECT body::text AS body
        FROM ai_explanation
        WHERE run_id = :runId AND kind = :kind AND target_key = :targetKey
          AND provider = :provider AND model_id = :modelId
          AND prompt_version = :promptVersion AND context_version = :contextVersion
        """;
    java.util.List<String> rows =
        jdbc.sql(sql)
            .param("runId", runId)
            .param("kind", kind)
            .param("targetKey", targetKey)
            .param("provider", provider)
            .param("modelId", modelId)
            .param("promptVersion", promptVersion)
            .param("contextVersion", contextVersion)
            .query(String.class)
            .list();
    if (rows.isEmpty()) return Optional.empty();
    try {
      return Optional.of(objectMapper.readValue(rows.get(0), Explanation.class));
    } catch (Exception e) {
      throw new IllegalStateException("Cache de explicação inválido");
    }
  }

  public boolean insertIfAbsent(
      UUID runId,
      Explanation explanation,
      int inputTokens,
      int outputTokens,
      long costMicros,
      Instant now) {
    String body;
    String manifest;
    try {
      body = objectMapper.writeValueAsString(explanation);
      manifest = objectMapper.writeValueAsString(explanation.contextManifest());
    } catch (Exception e) {
      throw new IllegalStateException("Falha ao serializar explicação");
    }
    int inserted =
        jdbc.sql(
                """
                INSERT INTO ai_explanation (
                  id, run_id, kind, target_key, provider, model_id, prompt_version,
                  context_version, context_manifest, status, body, input_tokens,
                  output_tokens, cost_micros, created_at
                )
                VALUES (
                  :id, :runId, :kind, :targetKey, :provider, :modelId, :promptVersion,
                  :contextVersion, CAST(:manifest AS jsonb), :status, CAST(:body AS jsonb),
                  :inputTokens, :outputTokens, :costMicros, :createdAt
                )
                ON CONFLICT (run_id, kind, target_key, provider, model_id, prompt_version, context_version)
                DO NOTHING
                """)
            .param("id", UUID.randomUUID())
            .param("runId", runId)
            .param("kind", explanation.kind())
            .param("targetKey", explanation.targetKey())
            .param("provider", explanation.model().provider())
            .param("modelId", explanation.model().modelId())
            .param("promptVersion", explanation.promptVersion())
            .param("contextVersion", explanation.contextManifest().contextVersion())
            .param("manifest", manifest)
            .param("status", explanation.status())
            .param("body", body)
            .param("inputTokens", inputTokens)
            .param("outputTokens", outputTokens)
            .param("costMicros", costMicros)
            .param("createdAt", java.sql.Timestamp.from(now))
            .update();
    return inserted == 1;
  }
}
