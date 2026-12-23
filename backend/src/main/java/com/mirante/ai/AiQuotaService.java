package com.mirante.ai;

import com.mirante.api.ApiException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Quotas diárias por usuário, teto mensal global e reserva transacional de uso de IA. */
@Service
public class AiQuotaService {

  private static final long AI_USAGE_ADVISORY_LOCK = 742001002L;

  private final AiUsageRepository usageRepository;
  private final JdbcClient jdbc;
  private final AiProperties properties;
  private final TransactionTemplate transactions;

  public AiQuotaService(
      AiUsageRepository usageRepository,
      JdbcClient jdbc,
      AiProperties properties,
      PlatformTransactionManager transactionManager) {
    this.usageRepository = usageRepository;
    this.jdbc = jdbc;
    this.properties = properties;
    this.transactions = new TransactionTemplate(transactionManager);
  }

  public record Reservation(
      UUID id,
      UUID userId,
      UUID runId,
      String requestKind,
      String provider,
      String modelId,
      int promptTokens,
      int completionTokens,
      int totalTokens,
      long costMicros) {}

  public record Completion(
      String status,
      int promptTokens,
      int completionTokens,
      int totalTokens,
      long costMicros) {}

  public record DailyUsage(long requestsUsed, long tokensUsed) {}

  public Reservation reserve(
      UUID userId,
      UUID runId,
      String requestKind,
      String provider,
      String modelId,
      int estimatedPromptTokens,
      int maxOutputTokens,
      Instant now) {
    if (userId == null || runId == null || requestKind == null || provider == null || modelId == null) {
      throw new IllegalArgumentException("Dados de reserva de IA inválidos");
    }
    if (estimatedPromptTokens < 0 || maxOutputTokens <= 0) {
      throw new IllegalArgumentException("Estimativa de tokens inválida");
    }
    int reservedPrompt = estimatedPromptTokens;
    int reservedCompletion = maxOutputTokens;
    int reservedTotal = saturatedSum(reservedPrompt, reservedCompletion);
    long reservedCost = costMicros(reservedPrompt, reservedCompletion);
    Instant effectiveNow = now == null ? Instant.now() : now;
    Reservation reservation =
        transactions.execute(
            status -> {
              jdbc.sql("SELECT pg_advisory_xact_lock(:lockKey)")
                  .param("lockKey", AI_USAGE_ADVISORY_LOCK)
                  .query((rs, rowNum) -> Boolean.TRUE)
                  .list();
              AiUsageRepository.UsageTotals usage =
                  usageRepository.userUsage(
                      userId, startOfDayUtc(effectiveNow), startOfNextDayUtc(effectiveNow));
              long requestLimit = properties.getDailyRequestsPerUser();
              if (usage.requests() + 1 > requestLimit) throw quotaExceeded();
              long tokenLimit = properties.getDailyTokensPerUser();
              if (reservedTotal > tokenLimit
                  || usage.tokens() > tokenLimit - reservedTotal) {
                throw quotaExceeded();
              }
              long budgetMicros = budgetMicros();
              long spent =
                  usageRepository.globalCostMicros(
                      startOfMonthUtc(effectiveNow), startOfNextMonthUtc(effectiveNow));
              if (reservedCost > budgetMicros || spent > budgetMicros - reservedCost) {
                throw budgetExceeded();
              }
              UUID id = UUID.randomUUID();
              usageRepository.insertReservation(
                  id,
                  userId,
                  runId,
                  requestKind,
                  provider,
                  modelId,
                  reservedPrompt,
                  reservedCompletion,
                  reservedTotal,
                  reservedCost,
                  effectiveNow);
              return new Reservation(
                  id,
                  userId,
                  runId,
                  requestKind,
                  provider,
                  modelId,
                  reservedPrompt,
                  reservedCompletion,
                  reservedTotal,
                  reservedCost);
            });
    if (reservation == null) throw new IllegalStateException("Reserva de IA não criada");
    return reservation;
  }

  public Completion resolve(
      Reservation reservation, boolean success, Integer promptTokens, Integer completionTokens) {
    if (reservation == null) throw new IllegalArgumentException("Reserva ausente");
    boolean hasUsage =
        promptTokens != null
            && completionTokens != null
            && promptTokens >= 0
            && completionTokens >= 0;
    int prompt = hasUsage ? promptTokens : reservation.promptTokens();
    int completion = hasUsage ? completionTokens : reservation.completionTokens();
    int total = hasUsage ? saturatedSum(prompt, completion) : reservation.totalTokens();
    long cost = hasUsage ? costMicros(prompt, completion) : reservation.costMicros();
    return new Completion(success ? "succeeded" : "failed", prompt, completion, total, cost);
  }

  public void recordCompletion(Reservation reservation, Completion completion) {
    usageRepository.complete(
        reservation.id(),
        completion.status(),
        completion.promptTokens(),
        completion.completionTokens(),
        completion.totalTokens(),
        completion.costMicros());
  }

  public DailyUsage dailyUsage(UUID userId, Instant now) {
    Instant effectiveNow = now == null ? Instant.now() : now;
    AiUsageRepository.UsageTotals totals =
        usageRepository.userUsage(
            userId, startOfDayUtc(effectiveNow), startOfNextDayUtc(effectiveNow));
    return new DailyUsage(totals.requests(), totals.tokens());
  }

  public boolean globalBudgetExhausted(Instant now) {
    Instant effectiveNow = now == null ? Instant.now() : now;
    long spent =
        usageRepository.globalCostMicros(
            startOfMonthUtc(effectiveNow), startOfNextMonthUtc(effectiveNow));
    return spent >= budgetMicros();
  }

  public long costMicros(int promptTokens, int completionTokens) {
    if (promptTokens < 0 || completionTokens < 0) {
      throw new IllegalArgumentException("Tokens inválidos");
    }
    BigDecimal input = properties.getInputUsdPerMillion();
    BigDecimal output = properties.getOutputUsdPerMillion();
    if (input == null || output == null) {
      throw new IllegalStateException("Preços de IA não configurados");
    }
    BigDecimal micros =
        BigDecimal.valueOf(promptTokens)
            .multiply(input)
            .add(BigDecimal.valueOf(completionTokens).multiply(output));
    return micros.setScale(0, RoundingMode.HALF_UP).longValueExact();
  }

  private long budgetMicros() {
    return properties
        .getGlobalMonthlyBudgetUsd()
        .movePointRight(6)
        .setScale(0, RoundingMode.HALF_UP)
        .longValueExact();
  }

  public static Instant startOfDayUtc(Instant now) {
    return now.atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant();
  }

  public static Instant startOfNextDayUtc(Instant now) {
    return now.atZone(ZoneOffset.UTC)
        .toLocalDate()
        .plusDays(1)
        .atStartOfDay(ZoneOffset.UTC)
        .toInstant();
  }

  public static Instant startOfMonthUtc(Instant now) {
    LocalDate first = now.atZone(ZoneOffset.UTC).toLocalDate().withDayOfMonth(1);
    return first.atStartOfDay(ZoneOffset.UTC).toInstant();
  }

  public static Instant startOfNextMonthUtc(Instant now) {
    LocalDate first =
        now.atZone(ZoneOffset.UTC).toLocalDate().withDayOfMonth(1).plusMonths(1);
    return first.atStartOfDay(ZoneOffset.UTC).toInstant();
  }

  private static int saturatedSum(int left, int right) {
    long sum = (long) left + right;
    return sum > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) sum;
  }

  private static ApiException quotaExceeded() {
    return new ApiException(
        HttpStatus.TOO_MANY_REQUESTS, "AI_QUOTA_EXCEEDED", "Quota diária de IA excedida");
  }

  private static ApiException budgetExceeded() {
    return new ApiException(
        HttpStatus.TOO_MANY_REQUESTS, "AI_BUDGET_EXCEEDED", "Orçamento global de IA esgotado");
  }
}
