package com.mirante.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModelArtifact(
    String modelVersion,
    List<ModelNode> nodes,
    List<ModelEdge> edges,
    List<ModelFlow> flows,
    List<ModelFinding> findings,
    List<ModelEvidence> evidence,
    List<ModelDiagnostic> diagnostics,
    ModelCoverage coverage) {}
