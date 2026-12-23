package com.mirante.ai;

/** Falha sanitizada do provedor de IA; nunca carrega chave, prompt ou corpo da resposta. */
public class AiProviderException extends RuntimeException {

  public AiProviderException(String message) {
    super(message);
  }

  public AiProviderException(String message, Throwable cause) {
    super(message, cause);
  }
}
