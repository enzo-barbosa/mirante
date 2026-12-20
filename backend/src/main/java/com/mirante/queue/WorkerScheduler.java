package com.mirante.queue;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Agenda o worker único; desligado em `app.worker.enabled=false` (perfil test/manual). */
@Component
@ConditionalOnProperty(prefix = "app.worker", name = "enabled", havingValue = "true", matchIfMissing = true)
public class WorkerScheduler {

  private static final Logger log = LoggerFactory.getLogger(WorkerScheduler.class);

  private final RunQueueWorker worker;
  private final RunRecoveryService recovery;

  public WorkerScheduler(RunQueueWorker worker, RunRecoveryService recovery) {
    this.worker = worker;
    this.recovery = recovery;
  }

  @Scheduled(fixedDelayString = "${app.worker.poll-interval-ms:1000}")
  public void poll() {
    if (!recovery.isReady()) return;
    try {
      worker.processNext();
    } catch (RuntimeException e) {
      log.error("Falha ao processar fila de análises ({})", e.getClass().getSimpleName());
    }
  }
}
