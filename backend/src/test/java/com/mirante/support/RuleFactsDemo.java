package com.mirante.support;

import java.nio.file.Files;
import java.nio.file.Path;

/** Executa o worker Java real sobre o fixture versionado rule-facts-demo para testes de regras. */
public final class RuleFactsDemo {

  public static final Path SNAPSHOT =
      Path.of("..", "workers", "java", "src", "test", "resources", "fixtures", "rule-facts-demo");
  public static final Path WORKER_JAR =
      Path.of("..", "workers", "java", "target", "mirante-java-worker.jar");

  private RuleFactsDemo() {}

  public static String factsJson(Path output) throws Exception {
    if (!Files.isRegularFile(WORKER_JAR)) {
      throw new IllegalStateException("jar do worker Java ausente: " + WORKER_JAR);
    }
    if (!Files.isDirectory(SNAPSHOT)) {
      throw new IllegalStateException("fixture rule-facts-demo ausente: " + SNAPSHOT);
    }
    Process process =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-jar",
                WORKER_JAR.toString(),
                "--root",
                SNAPSHOT.toString(),
                "--output",
                output.toString())
            .redirectErrorStream(true)
            .start();
    String outputText = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    int exit = process.waitFor();
    if (exit != 0) {
      throw new IllegalStateException("worker Java falhou (" + exit + "): " + outputText);
    }
    return Files.readString(output);
  }
}
