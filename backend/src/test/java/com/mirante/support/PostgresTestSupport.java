package com.mirante.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** PostgreSQL 17 real via Testcontainers, compartilhado entre as classes de teste da JVM. */
public final class PostgresTestSupport {

  public static final PostgreSQLContainer CONTAINER =
      new PostgreSQLContainer("postgres:17-alpine")
          .withDatabaseName("mirante_test")
          .withUsername("mirante")
          .withPassword("mirante");

  public static final Path STORAGE_ROOT = createStorageRoot();

  static {
    CONTAINER.start();
  }

  private PostgresTestSupport() {}

  public static void register(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", CONTAINER::getJdbcUrl);
    registry.add("spring.datasource.username", CONTAINER::getUsername);
    registry.add("spring.datasource.password", CONTAINER::getPassword);
    registry.add("app.storage.root", () -> STORAGE_ROOT.toString());
  }

  private static Path createStorageRoot() {
    try {
      return Files.createTempDirectory("mirante-test-storage-");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
