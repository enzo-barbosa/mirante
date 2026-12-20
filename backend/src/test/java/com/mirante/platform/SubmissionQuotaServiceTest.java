package com.mirante.platform;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SubmissionQuotaServiceTest {

  @Test
  void rejectsInvalidLimitConfiguration() {
    LimitsProperties active = new LimitsProperties();
    active.setMaxActiveRunsPerUser(0);
    assertThatThrownBy(() -> new SubmissionQuotaService(null, null, active))
        .isInstanceOf(IllegalArgumentException.class);

    LimitsProperties queue = new LimitsProperties();
    queue.setMaxQueueSize(0);
    assertThatThrownBy(() -> new SubmissionQuotaService(null, null, queue))
        .isInstanceOf(IllegalArgumentException.class);

    LimitsProperties storage = new LimitsProperties();
    storage.setMaxStorageBytesPerUser(0);
    assertThatThrownBy(() -> new SubmissionQuotaService(null, null, storage))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
