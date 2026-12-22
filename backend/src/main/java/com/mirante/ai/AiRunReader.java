package com.mirante.ai;

import java.util.Optional;
import java.util.UUID;

/** Porta de leitura do run para o context builder; implementação persistida na F7a e fakes em teste. */
public interface AiRunReader {

  Optional<AiRunMaterial> load(UUID runId, String kind, String targetKey);
}
