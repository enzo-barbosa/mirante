package com.mirante.rules;

import com.mirante.model.ModelFinding;
import java.util.List;

/** Saída de uma regra antes da política de confiança do motor. */
public record RuleOutcome(List<ModelFinding> findings) {
  public RuleOutcome {
    findings = findings == null ? List.of() : List.copyOf(findings);
  }
}
