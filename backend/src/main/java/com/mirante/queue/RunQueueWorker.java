package com.mirante.queue;

import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Worker único: reivindica e executa um run por chamada. */
@Service
public class RunQueueWorker {

  private static final Logger log = LoggerFactory.getLogger(RunQueueWorker.class);

  private final RunStateService state;
  private final RunExecutionService execution;

  public RunQueueWorker(RunStateService state, RunExecutionService execution) {
    this.state = state;
    this.execution = execution;
  }

  public synchronized boolean processNext() {
    Optional<ClaimedRun> claimed = state.claimNext();
    if (claimed.isEmpty()) return false;
    try {
      execution.execute(claimed.get());
    } catch (RuntimeException e) {
      log.error("Falha ao executar run reivindicado ({})", e.getClass().getSimpleName());
    }
    return true;
  }
}
