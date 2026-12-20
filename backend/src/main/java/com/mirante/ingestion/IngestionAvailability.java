package com.mirante.ingestion;

import com.mirante.api.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Porta única do kill switch de ingestão; mensagens/logs sem dados do usuário ou payload. */
@Component
public class IngestionAvailability {

  private static final Logger log = LoggerFactory.getLogger(IngestionAvailability.class);

  private final IngestionSwitchProperties properties;

  public IngestionAvailability(IngestionSwitchProperties properties) {
    this.properties = properties;
  }

  public void requireEnabled() {
    if (properties.isEnabled()) return;
    log.warn("Submissão recusada: ingestão desabilitada pelo kill switch");
    throw new ApiException(
        HttpStatus.SERVICE_UNAVAILABLE, "INGESTION_DISABLED", "Ingestão desabilitada");
  }
}
