package com.mirante.worker.java;

import com.mirante.worker.java.extract.TextSafety;
import com.mirante.worker.java.facts.FactsArtifact;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/** CLI do worker Java: {@code --root <snapshot> --output <facts.json>}. */
public final class WorkerCli {

  public static final int EXIT_OK = 0;
  public static final int EXIT_FAILURE = 1;
  public static final int EXIT_USAGE = 2;

  static final String USAGE =
      "Uso: java -jar mirante-java-worker.jar --root <snapshot> --output <facts.json>";

  private WorkerCli() {}

  public static void main(String[] args) {
    System.exit(run(args, System.out, System.err));
  }

  public static int run(String[] args, PrintStream out, PrintStream err) {
    String rootArg = null;
    String outputArg = null;
    for (int i = 0; i < args.length; i++) {
      String arg = args[i];
      if ("--help".equals(arg) || "-h".equals(arg)) {
        out.println(USAGE);
        return EXIT_OK;
      }
      if ("--root".equals(arg)) {
        if (rootArg != null || i + 1 >= args.length) return usage(err, "Opção --root inválida");
        rootArg = args[++i];
      } else if ("--output".equals(arg)) {
        if (outputArg != null || i + 1 >= args.length) {
          return usage(err, "Opção --output inválida");
        }
        outputArg = args[++i];
      } else {
        return usage(err, "Argumento desconhecido: " + TextSafety.sanitize(arg, 80));
      }
    }
    if (rootArg == null || outputArg == null || rootArg.isBlank() || outputArg.isBlank()) {
      return usage(err, "Opções --root e --output são obrigatórias");
    }

    Path root;
    Path output;
    try {
      root = Path.of(rootArg).toAbsolutePath().normalize();
      output = Path.of(outputArg).toAbsolutePath().normalize();
    } catch (InvalidPathException e) {
      return usage(err, "Caminho inválido");
    }
    if (!Files.isDirectory(root)) {
      err.println("Raiz inexistente ou não é diretório: " + TextSafety.sanitize(rootArg, 200));
      return EXIT_FAILURE;
    }

    try {
      FactsArtifact artifact = FactsExtractor.extract(root);
      AtomicFileWriter.write(output, FactsJson.toJson(artifact));
      return EXIT_OK;
    } catch (Exception e) {
      err.println("Falha ao executar worker: " + e.getClass().getSimpleName());
      return EXIT_FAILURE;
    }
  }

  private static int usage(PrintStream err, String message) {
    err.println(message);
    err.println(USAGE);
    return EXIT_USAGE;
  }
}
