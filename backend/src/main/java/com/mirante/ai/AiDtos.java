package com.mirante.ai;

/** DTOs públicos da camada de IA (F7b), em camelCase. */
public final class AiDtos {

  private AiDtos() {}

  public record ExplanationRequest(String kind, String targetKey, Boolean consent) {}

  public record QuestionRequest(String question, Boolean consent) {}

  public record AiStatusView(
      boolean enabled,
      String providerName,
      boolean consentRequired,
      long dailyRequestsUsed,
      int dailyRequestsLimit,
      long dailyTokensUsed,
      int dailyTokensLimit,
      boolean globalBudgetExhausted) {}
}
