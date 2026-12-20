package com.mirante.queue;

/** Falha estável do subprocesso do worker Java. */
public class WorkerException extends RuntimeException {

  private final String code;

  public WorkerException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
