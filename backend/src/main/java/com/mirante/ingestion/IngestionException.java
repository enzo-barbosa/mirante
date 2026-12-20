package com.mirante.ingestion;

/** Falha de ingestão com código estável do catálogo de ingestão. */
public class IngestionException extends RuntimeException {

  private final String code;

  public IngestionException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
