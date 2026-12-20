package com.mirante.persistence;

import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.storage")
public class StorageProperties {

  private Path root = Path.of("./data");

  public Path getRoot() {
    return root;
  }

  public void setRoot(Path root) {
    this.root = root;
  }
}
