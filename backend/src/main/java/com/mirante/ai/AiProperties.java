package com.mirante.ai;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuração da camada de IA (ADR-0007/ADR-0016); desligada por padrão. */
@ConfigurationProperties(prefix = "app.ai")
public class AiProperties {

  private boolean enabled = false;
  private String baseUrl = "";
  private String model = "";
  private String apiKey = "";
  private String providerName = "openai-compatible";
  private Duration timeout = Duration.ofSeconds(45);
  private int contextTokenBudget = AiContextBuilder.DEFAULT_TOKEN_BUDGET;
  private int maxOutputTokens = 1500;
  private int dailyRequestsPerUser = 20;
  private int dailyTokensPerUser = 200_000;
  private BigDecimal globalMonthlyBudgetUsd = new BigDecimal("5");
  private BigDecimal inputUsdPerMillion;
  private BigDecimal outputUsdPerMillion;

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }

  public String getBaseUrl() {
    return baseUrl;
  }

  public void setBaseUrl(String baseUrl) {
    this.baseUrl = baseUrl;
  }

  public String getModel() {
    return model;
  }

  public void setModel(String model) {
    this.model = model;
  }

  public String getApiKey() {
    return apiKey;
  }

  public void setApiKey(String apiKey) {
    this.apiKey = apiKey;
  }

  public String getProviderName() {
    return providerName;
  }

  public void setProviderName(String providerName) {
    this.providerName = providerName;
  }

  public Duration getTimeout() {
    return timeout;
  }

  public void setTimeout(Duration timeout) {
    this.timeout = timeout;
  }

  public int getContextTokenBudget() {
    return contextTokenBudget;
  }

  public void setContextTokenBudget(int contextTokenBudget) {
    this.contextTokenBudget = contextTokenBudget;
  }

  public int getMaxOutputTokens() {
    return maxOutputTokens;
  }

  public void setMaxOutputTokens(int maxOutputTokens) {
    this.maxOutputTokens = maxOutputTokens;
  }

  public int getDailyRequestsPerUser() {
    return dailyRequestsPerUser;
  }

  public void setDailyRequestsPerUser(int dailyRequestsPerUser) {
    this.dailyRequestsPerUser = dailyRequestsPerUser;
  }

  public int getDailyTokensPerUser() {
    return dailyTokensPerUser;
  }

  public void setDailyTokensPerUser(int dailyTokensPerUser) {
    this.dailyTokensPerUser = dailyTokensPerUser;
  }

  public BigDecimal getGlobalMonthlyBudgetUsd() {
    return globalMonthlyBudgetUsd;
  }

  public void setGlobalMonthlyBudgetUsd(BigDecimal globalMonthlyBudgetUsd) {
    this.globalMonthlyBudgetUsd = globalMonthlyBudgetUsd;
  }

  public BigDecimal getInputUsdPerMillion() {
    return inputUsdPerMillion;
  }

  public void setInputUsdPerMillion(BigDecimal inputUsdPerMillion) {
    this.inputUsdPerMillion = inputUsdPerMillion;
  }

  public BigDecimal getOutputUsdPerMillion() {
    return outputUsdPerMillion;
  }

  public void setOutputUsdPerMillion(BigDecimal outputUsdPerMillion) {
    this.outputUsdPerMillion = outputUsdPerMillion;
  }

  /** Valida a configuração sem nunca ecoar a chave em mensagens de erro. */
  public void validate() {
    if (timeout == null || timeout.isZero() || timeout.isNegative()) {
      throw new IllegalArgumentException("app.ai.timeout inválido");
    }
    if (contextTokenBudget < AiContextBuilder.MIN_TOKEN_BUDGET
        || contextTokenBudget > AiContextBuilder.MAX_TOKEN_BUDGET) {
      throw new IllegalArgumentException("app.ai.context-token-budget inválido");
    }
    if (maxOutputTokens <= 0 || maxOutputTokens > 32768) {
      throw new IllegalArgumentException("app.ai.max-output-tokens inválido");
    }
    if (dailyRequestsPerUser <= 0) {
      throw new IllegalArgumentException("app.ai.daily-requests-per-user inválido");
    }
    if (dailyTokensPerUser <= 0) {
      throw new IllegalArgumentException("app.ai.daily-tokens-per-user inválido");
    }
    if (globalMonthlyBudgetUsd == null
        || globalMonthlyBudgetUsd.compareTo(BigDecimal.ZERO) <= 0) {
      throw new IllegalArgumentException("app.ai.global-monthly-budget-usd inválido");
    }
    if (inputUsdPerMillion != null && inputUsdPerMillion.compareTo(BigDecimal.ZERO) < 0
        || outputUsdPerMillion != null && outputUsdPerMillion.compareTo(BigDecimal.ZERO) < 0) {
      throw new IllegalArgumentException("app.ai preço por milhão de tokens inválido");
    }
    if (providerName == null || providerName.isBlank()) {
      throw new IllegalArgumentException("app.ai.provider-name inválido");
    }
    if (inputUsdPerMillion != null
        && inputUsdPerMillion.scale() > 12
        || outputUsdPerMillion != null && outputUsdPerMillion.scale() > 12) {
      throw new IllegalArgumentException("app.ai preço por milhão de tokens inválido");
    }
    if (!enabled) return;
    if (baseUrl == null || baseUrl.isBlank()) {
      throw new IllegalArgumentException("app.ai.base-url obrigatório com IA habilitada");
    }
    URI uri;
    try {
      uri = URI.create(baseUrl.trim());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("app.ai.base-url inválido");
    }
    if (!uri.isAbsolute()
        || uri.getScheme() == null
        || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
        || uri.getHost() == null
        || uri.getHost().isBlank()
        || uri.getUserInfo() != null
        || uri.getQuery() != null
        || uri.getFragment() != null) {
      throw new IllegalArgumentException("app.ai.base-url inválido");
    }
    if (model == null || model.isBlank()) {
      throw new IllegalArgumentException("app.ai.model obrigatório com IA habilitada");
    }
    if (apiKey == null || apiKey.isBlank()) {
      throw new IllegalArgumentException("app.ai.api-key obrigatório com IA habilitada");
    }
    if (inputUsdPerMillion == null || outputUsdPerMillion == null) {
      throw new IllegalArgumentException(
          "app.ai.input-usd-per-million e app.ai.output-usd-per-million obrigatórios com IA habilitada");
    }
  }
}
