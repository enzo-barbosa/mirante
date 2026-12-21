package com.mirante.rules;

/** Contrato de uma regra determinística que lê o modelo em memória e os fatos de regra. */
public interface Rule {
  RuleMetadata metadata();

  RuleOutcome evaluate(RuleContext context);
}
