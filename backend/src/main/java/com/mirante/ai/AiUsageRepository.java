package com.mirante.ai;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Acesso SQL às linhas de uso/custo de IA (V5), sempre sem prompt/pergunta/resposta. */
@Repository
public class AiUsageRepository {

  private final JdbcClient jdbc;

  public AiUsageRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public UsageTotals userUsage(UUID userId, Instant from, Instant to) {
    return jdbc.sql(
            """
            SELECT count(*) AS requests,
              COALESCE(sum(total_tokens), 0)::bigint AS tokens,
              COALESCE(sum(cost_micros), 0)::bigint AS cost_micros
            FROM ai_usage
            WHERE user_id = :userId AND created_at >= :from AND created_at < :to
            """)
        .param("userId", userId)
        .param("from", Timestamp.from(from))
        .param("to", Timestamp.from(to))
        .query(
            (rs, rowNum) ->
                new UsageTotals(rs.getLong("requests"), rs.getLong("tokens"), rs.getLong("cost_micros")))
        .single();
  }

  public long globalCostMicros(Instant from, Instant to) {
    Long total =
        jdbc.sql(
                """
                SELECT COALESCE(sum(cost_micros), 0)::bigint
                FROM ai_usage
                WHERE created_at >= :from AND created_at < :to
                """)
            .param("from", Timestamp.from(from))
            .param("to", Timestamp.from(to))
            .query(Long.class)
            .single();
    return total == null ? 0L : total;
  }

  public void insertReservation(
      UUID id,
      UUID userId,
      UUID runId,
      String requestKind,
      String provider,
      String modelId,
      int promptTokens,
      int completionTokens,
      int totalTokens,
      long costMicros,
      Instant now) {
    jdbc.sql(
            """
            INSERT INTO ai_usage (
              id, user_id, run_id, request_kind, provider, model_id, status,
              prompt_tokens, completion_tokens, total_tokens, cost_micros, created_at
            )
            VALUES (
              :id, :userId, :runId, :requestKind, :provider, :modelId, 'reserved',
              :promptTokens, :completionTokens, :totalTokens, :costMicros, :createdAt
            )
            """)
        .param("id", id)
        .param("userId", userId)
        .param("runId", runId)
        .param("requestKind", requestKind)
        .param("provider", provider)
        .param("modelId", modelId)
        .param("promptTokens", promptTokens)
        .param("completionTokens", completionTokens)
        .param("totalTokens", totalTokens)
        .param("costMicros", costMicros)
        .param("createdAt", Timestamp.from(now))
        .update();
  }

  public Optional<UsageRow> findForUpdate(UUID id) {
    return jdbc.sql(
            """
            SELECT user_id, run_id, status, prompt_tokens, completion_tokens,
              total_tokens, cost_micros
            FROM ai_usage
            WHERE id = :id
            FOR UPDATE
            """)
        .param("id", id)
        .query(
            (rs, rowNum) ->
                new UsageRow(
                    rs.getObject("user_id", UUID.class),
                    rs.getObject("run_id", UUID.class),
                    rs.getString("status"),
                    rs.getInt("prompt_tokens"),
                    rs.getInt("completion_tokens"),
                    rs.getInt("total_tokens"),
                    rs.getLong("cost_micros")))
        .list()
        .stream()
        .findFirst();
  }

  public void updateUsage(
      UUID id, int promptTokens, int completionTokens, int totalTokens, long costMicros) {
    jdbc.sql(
            """
            UPDATE ai_usage
            SET prompt_tokens = :promptTokens, completion_tokens = :completionTokens,
              total_tokens = :totalTokens, cost_micros = :costMicros
            WHERE id = :id
            """)
        .param("id", id)
        .param("promptTokens", promptTokens)
        .param("completionTokens", completionTokens)
        .param("totalTokens", totalTokens)
        .param("costMicros", costMicros)
        .update();
  }

  public void updateStatus(UUID id, String status) {
    jdbc.sql("UPDATE ai_usage SET status = :status WHERE id = :id")
        .param("id", id)
        .param("status", status)
        .update();
  }

  public void complete(
      UUID id,
      String status,
      int promptTokens,
      int completionTokens,
      int totalTokens,
      long costMicros) {
    jdbc.sql(
            """
            UPDATE ai_usage
            SET status = :status, prompt_tokens = :promptTokens,
              completion_tokens = :completionTokens, total_tokens = :totalTokens,
              cost_micros = :costMicros
            WHERE id = :id
            """)
        .param("id", id)
        .param("status", status)
        .param("promptTokens", promptTokens)
        .param("completionTokens", completionTokens)
        .param("totalTokens", totalTokens)
        .param("costMicros", costMicros)
        .update();
  }

  public record UsageTotals(long requests, long tokens, long costMicros) {}

  public record UsageRow(
      UUID userId,
      UUID runId,
      String status,
      int promptTokens,
      int completionTokens,
      int totalTokens,
      long costMicros) {}
}
