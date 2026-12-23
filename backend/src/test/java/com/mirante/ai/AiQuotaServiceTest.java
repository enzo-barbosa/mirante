package com.mirante.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AiQuotaServiceTest {

  @Test
  void computesCostMicrosFromPricesPerMillionTokens() {
    AiProperties properties = new AiProperties();
    properties.setInputUsdPerMillion(new BigDecimal("2"));
    properties.setOutputUsdPerMillion(new BigDecimal("4"));
    AiQuotaService service = new AiQuotaService(null, null, properties, null);
    assertThat(service.costMicros(100, 50)).isEqualTo(400);
    assertThat(service.costMicros(0, 0)).isZero();
    assertThatThrownBy(() -> service.costMicros(-1, 0))
        .isInstanceOf(IllegalArgumentException.class);

    AiProperties missing = new AiProperties();
    AiQuotaService withoutPrices = new AiQuotaService(null, null, missing, null);
    assertThatThrownBy(() -> withoutPrices.costMicros(1, 1))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void computesUtcDayAndMonthBoundaries() {
    Instant instant = Instant.parse("2026-12-22T23:59:59Z");
    assertThat(AiQuotaService.startOfDayUtc(instant))
        .isEqualTo(Instant.parse("2026-12-22T00:00:00Z"));
    assertThat(AiQuotaService.startOfMonthUtc(instant))
        .isEqualTo(Instant.parse("2026-12-01T00:00:00Z"));
    assertThat(AiQuotaService.startOfMonthUtc(Instant.parse("2027-01-01T00:00:00Z")))
        .isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
    assertThat(AiQuotaService.startOfNextDayUtc(instant))
        .isEqualTo(Instant.parse("2026-12-23T00:00:00Z"));
    assertThat(AiQuotaService.startOfNextMonthUtc(instant))
        .isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
  }

  @Test
  void resolvesActualOrReservedUsageAndStatus() {
    AiProperties properties = new AiProperties();
    properties.setInputUsdPerMillion(new BigDecimal("2"));
    properties.setOutputUsdPerMillion(new BigDecimal("4"));
    AiQuotaService service = new AiQuotaService(null, null, properties, null);
    AiQuotaService.Reservation reservation =
        new AiQuotaService.Reservation(
            java.util.UUID.randomUUID(),
            java.util.UUID.randomUUID(),
            java.util.UUID.randomUUID(),
            "module",
            "provider",
            "model",
            100,
            50,
            150,
            400);
    AiQuotaService.Completion actual = service.resolve(reservation, true, 80, 20);
    assertThat(actual.status()).isEqualTo("succeeded");
    assertThat(actual.promptTokens()).isEqualTo(80);
    assertThat(actual.completionTokens()).isEqualTo(20);
    assertThat(actual.totalTokens()).isEqualTo(100);
    assertThat(actual.costMicros()).isEqualTo(240);

    AiQuotaService.Completion noUsage = service.resolve(reservation, true, null, 20);
    assertThat(noUsage.promptTokens()).isEqualTo(100);
    assertThat(noUsage.completionTokens()).isEqualTo(50);
    assertThat(noUsage.totalTokens()).isEqualTo(150);
    assertThat(noUsage.costMicros()).isEqualTo(400);

    AiQuotaService.Completion failed = service.resolve(reservation, false, null, null);
    assertThat(failed.status()).isEqualTo("failed");
    assertThat(failed.totalTokens()).isEqualTo(150);

    assertThatThrownBy(() -> service.resolve(null, true, 1, 1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsInvalidReservationArgumentsBeforeTouchingDatabase() {
    AiQuotaService service = new AiQuotaService(null, null, new AiProperties(), null);
    assertThatThrownBy(
            () -> service.reserve(null, null, null, null, null, 1, 1, Instant.now()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                service.reserve(
                    java.util.UUID.randomUUID(),
                    java.util.UUID.randomUUID(),
                    "module",
                    "p",
                    "m",
                    -1,
                    1,
                    Instant.now()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                service.reserve(
                    java.util.UUID.randomUUID(),
                    java.util.UUID.randomUUID(),
                    "module",
                    "p",
                    "m",
                    1,
                    0,
                    Instant.now()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
