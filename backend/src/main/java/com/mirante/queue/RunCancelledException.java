package com.mirante.queue;

/** Sinaliza que a execução foi cancelada por solicitação do dono. */
public class RunCancelledException extends RuntimeException {

  public RunCancelledException(String message) {
    super(message);
  }
}
