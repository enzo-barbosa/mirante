package com.mirante.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class AiPropertiesTest {

  private static AiProperties enabled() {
    AiProperties properties = new AiProperties();
    properties.setEnabled(true);
    properties.setBaseUrl("https://api.example.invalid/v1");
    properties.setModel("model-x");
    properties.setApiKey("test-key");
    properties.setInputUsdPerMillion(new BigDecimal("0.50"));
    properties.setOutputUsdPerMillion(new BigDecimal("1.50"));
    return properties;
  }

  @Test
  void disabledDefaultsAreValidWithoutProviderConfig() {
    AiProperties properties = new AiProperties();
    properties.validate();
    assertThat(properties.isEnabled()).isFalse();
    assertThat(properties.getTimeout()).isEqualTo(Duration.ofSeconds(45));
    assertThat(properties.getContextTokenBudget()).isEqualTo(8000);
    assertThat(properties.getMaxOutputTokens()).isEqualTo(1500);
    assertThat(properties.getDailyRequestsPerUser()).isEqualTo(20);
    assertThat(properties.getDailyTokensPerUser()).isEqualTo(200_000);
    assertThat(properties.getGlobalMonthlyBudgetUsd()).isEqualByComparingTo("5");
    assertThat(properties.getProviderName()).isEqualTo("openai-compatible");
  }

  @Test
  void enabledValidConfigPassesIncludingLocalHttpBaseUrl() {
    AiProperties properties = enabled();
    properties.validate();
    properties.setBaseUrl("http://127.0.0.1:8080/v1/");
    properties.validate();
    properties.setBaseUrl("http://localhost:8080");
    properties.validate();
  }

  @Test
  void enabledRequiresUrlModelKeyAndPricesWithoutLeakingKey() {
    AiProperties missingUrl = enabled();
    missingUrl.setBaseUrl(" ");
    assertThatThrownBy(missingUrl::validate).isInstanceOf(IllegalArgumentException.class);

    AiProperties invalidUrl = enabled();
    invalidUrl.setBaseUrl("ftp://example.com/v1");
    assertThatThrownBy(invalidUrl::validate).isInstanceOf(IllegalArgumentException.class);

    AiProperties urlWithCredentials = enabled();
    urlWithCredentials.setBaseUrl("https://user:pass@example.com/v1");
    assertThatThrownBy(urlWithCredentials::validate).isInstanceOf(IllegalArgumentException.class);

    AiProperties urlWithQuery = enabled();
    urlWithQuery.setBaseUrl("https://example.com/v1?key=x");
    assertThatThrownBy(urlWithQuery::validate).isInstanceOf(IllegalArgumentException.class);

    AiProperties missingModel = enabled();
    missingModel.setModel(" ");
    assertThatThrownBy(missingModel::validate)
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("test-key");

    AiProperties missingKey = enabled();
    missingKey.setApiKey("");
    assertThatThrownBy(missingKey::validate)
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("test-key");

    AiProperties missingPrices = enabled();
    missingPrices.setInputUsdPerMillion(null);
    assertThatThrownBy(missingPrices::validate)
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("input-usd-per-million");
  }

  @Test
  void rejectsInvalidLimitsAndPricesEvenWhenDisabled() {
    assertInvalid(p -> p.setTimeout(Duration.ZERO));
    assertInvalid(p -> p.setTimeout(null));
    assertInvalid(p -> p.setContextTokenBudget(10));
    assertInvalid(p -> p.setContextTokenBudget(999999));
    assertInvalid(p -> p.setMaxOutputTokens(0));
    assertInvalid(p -> p.setDailyRequestsPerUser(0));
    assertInvalid(p -> p.setDailyTokensPerUser(0));
    assertInvalid(p -> p.setGlobalMonthlyBudgetUsd(BigDecimal.ZERO));
    assertInvalid(p -> p.setGlobalMonthlyBudgetUsd(null));
    assertInvalid(p -> p.setInputUsdPerMillion(new BigDecimal("-0.01")));
    assertInvalid(p -> p.setOutputUsdPerMillion(new BigDecimal("-0.01")));
    assertInvalid(p -> p.setProviderName(" "));
    assertInvalid(p -> p.setInputUsdPerMillion(new BigDecimal("0.1234567890123")));
  }

  private static void assertInvalid(java.util.function.Consumer<AiProperties> mutator) {
    AiProperties properties = new AiProperties();
    mutator.accept(properties);
    assertThatThrownBy(properties::validate)
        .isInstanceOf(IllegalArgumentException.class);
  }
}
