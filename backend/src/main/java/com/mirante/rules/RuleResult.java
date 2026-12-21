package com.mirante.rules;

import com.mirante.model.ModelArtifact;

/** Resultado da aplicação do motor: modelo com achados/diagnósticos/cobertura e versão do ruleset. */
public record RuleResult(ModelArtifact model, String rulesetVersion) {}
