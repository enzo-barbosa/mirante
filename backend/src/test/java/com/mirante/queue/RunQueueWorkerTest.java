package com.mirante.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RunQueueWorkerTest {

  private final RunStateService state = mock(RunStateService.class);
  private final RunExecutionService execution = mock(RunExecutionService.class);
  private final RunQueueWorker worker = new RunQueueWorker(state, execution);

  @Test
  void returnsFalseWhenQueueIsEmpty() {
    when(state.claimNext()).thenReturn(Optional.empty());

    assertThat(worker.processNext()).isFalse();

    verifyNoInteractions(execution);
  }

  @Test
  void claimsExecutesAndReturnsTrue() {
    ClaimedRun claim = new ClaimedRun(UUID.randomUUID(), UUID.randomUUID());
    when(state.claimNext()).thenReturn(Optional.of(claim));

    assertThat(worker.processNext()).isTrue();

    verify(execution).execute(claim);
  }

  @Test
  void swallowsUnexpectedExecutionFailureAndReportsClaimedRun() {
    ClaimedRun claim = new ClaimedRun(UUID.randomUUID(), UUID.randomUUID());
    when(state.claimNext()).thenReturn(Optional.of(claim));
    org.mockito.Mockito.doThrow(new IllegalStateException("falha inesperada"))
        .when(execution)
        .execute(claim);

    assertThat(worker.processNext()).isTrue();

    verify(execution).execute(claim);
  }

  @Test
  void schedulerWaitsForRecoveryAndDelegatesCatchesUnexpectedErrors() {
    RunQueueWorker mockedWorker = mock(RunQueueWorker.class);
    RunRecoveryService recovery = mock(RunRecoveryService.class);
    WorkerScheduler scheduler = new WorkerScheduler(mockedWorker, recovery);
    when(recovery.isReady()).thenReturn(false);
    scheduler.poll();
    verifyNoInteractions(mockedWorker);

    when(recovery.isReady()).thenReturn(true);
    when(mockedWorker.processNext()).thenThrow(new IllegalStateException("falha"));

    scheduler.poll();

    verify(mockedWorker).processNext();
  }
}
