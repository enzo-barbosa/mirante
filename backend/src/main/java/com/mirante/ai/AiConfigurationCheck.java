package com.mirante.ai;

import org.springframework.stereotype.Component;

/** Falha cedo na inicialização quando a configuração de IA é inválida. */
@Component
public class AiConfigurationCheck {

  public AiConfigurationCheck(AiProperties properties) {
    properties.validate();
  }
}
