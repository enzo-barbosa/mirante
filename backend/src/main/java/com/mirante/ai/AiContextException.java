package com.mirante.ai;

/** Falha de domínio da montagem/validação de contexto/Explanation, com código estável de catálogo. */
public class AiContextException extends RuntimeException {

  private final String code;

  public AiContextException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
