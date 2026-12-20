package com.mirante.queue;

import java.util.UUID;

/** Run reivindicado para execução e snapshot associado. */
public record ClaimedRun(UUID runId, UUID snapshotId) {}
