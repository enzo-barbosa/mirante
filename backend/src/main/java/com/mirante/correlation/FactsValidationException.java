package com.mirante.correlation;

public class FactsValidationException extends CorrelationException {

  public FactsValidationException(String message) {
    super("FACTS_INVALID", message);
  }
}
