package com.mirante.analysis;

import java.util.UUID;

public record PipelineResult(UUID runId, boolean success, String errorCode) {}
