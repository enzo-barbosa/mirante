package com.mirante.queue;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Agenda a limpeza periódica; desligado em `app.cleanup.enabled=false` (testes/manual). */
@Component
@ConditionalOnProperty(
    prefix = "app.cleanup",
    name = "enabled",
    havingValue = "true",
    matchIfMissing = true)
public class CleanupScheduler {

  private static final Logger log = LoggerFactory.getLogger(CleanupScheduler.class);

  private final RunCleanupService cleanup;

  public CleanupScheduler(RunCleanupService cleanup) {
    this.cleanup = cleanup;
  }

  @Scheduled(fixedDelayString = "${app.cleanup.interval-ms:3600000}")
  public void poll() {
    try {
      cleanup.cleanupExpired(Instant.now());
    } catch (RuntimeException e) {
      log.error("Falha na limpeza periódica ({})", e.getClass().getSimpleName());
    }
  }
}
