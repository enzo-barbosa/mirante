package com.mirante.ai;

/** Erro de ferramenta com código estável e mensagem sanitizada (nunca inclui argumentos/fonte). */
class AiToolException extends RuntimeException {

  private final String code;

  AiToolException(String code, String message) {
    super(message);
    this.code = code;
  }

  String code() {
    return code;
  }
}
