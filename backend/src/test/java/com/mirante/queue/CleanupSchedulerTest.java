package com.mirante.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class CleanupSchedulerTest {

  @Test
  void runsCleanupAndSwallowsUnexpectedFailure() {
    RunCleanupService cleanup = mock(RunCleanupService.class);
    CleanupScheduler scheduler = new CleanupScheduler(cleanup);

    scheduler.poll();
    verify(cleanup).cleanupExpired(any(Instant.class));

    doThrow(new IllegalStateException("falha")).when(cleanup).cleanupExpired(any(Instant.class));
    scheduler.poll();
  }

  @Test
  void rejectsInvalidCleanupConfiguration() {
    CleanupProperties expired = new CleanupProperties();
    expired.setFailedRunRetention(Duration.ZERO);
    assertThatThrownBy(() -> new RunCleanupService(null, null, null, expired))
        .isInstanceOf(IllegalArgumentException.class);

    CleanupProperties negative = new CleanupProperties();
    negative.setFailedRunRetention(Duration.ofHours(-1));
    assertThatThrownBy(() -> new RunCleanupService(null, null, null, negative))
        .isInstanceOf(IllegalArgumentException.class);

    CleanupProperties interval = new CleanupProperties();
    interval.setIntervalMs(0);
    assertThatThrownBy(() -> new RunCleanupService(null, null, null, interval))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
