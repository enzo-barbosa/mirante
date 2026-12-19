package com.mirante.worker.java.extract;

/** Limites de entrada do worker (arquivo acima do teto é ignorado com diagnóstico). */
public final class ExtractionLimits {

  /** Teto por arquivo de texto lido pelo worker (1 MiB). Acima disso: diagnóstico, nunca parse. */
  public static final long MAX_TEXT_FILE_BYTES = 1_048_576L;

  private ExtractionLimits() {}
}
