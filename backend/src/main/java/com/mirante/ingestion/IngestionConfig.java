package com.mirante.ingestion;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({
  IngestionProperties.class,
  GitHubProperties.class,
  IngestionSwitchProperties.class
})
public class IngestionConfig {}
