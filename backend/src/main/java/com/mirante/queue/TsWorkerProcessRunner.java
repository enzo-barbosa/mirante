package com.mirante.queue;

import com.mirante.persistence.ArtifactStorage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Executa o worker TypeScript em subprocesso Node isolado quando o snapshot tem frontend. */
@Service
public class TsWorkerProcessRunner {

  private static final Logger log = LoggerFactory.getLogger(TsWorkerProcessRunner.class);
  private static final long POLL_SLICE_MILLIS = 250L;
  private static final int MAX_FRONTEND_SCAN_DEPTH = 12;
  private static final Set<String> IGNORED_DIRECTORIES =
      Set.of(
          "node_modules",
          ".git",
          "dist",
          "build",
          "coverage",
          "out",
          ".next",
          ".turbo",
          "data",
          "test",
          "tests",
          "__tests__",
          "fixtures",
          "__fixtures__",
          "e2e",
          "playwright");

  private final WorkerProperties properties;
  private final ArtifactStorage storage;

  public TsWorkerProcessRunner(WorkerProperties properties, ArtifactStorage storage) {
    if (properties.getNodeExecutable() == null || properties.getNodeExecutable().isBlank()) {
      throw new IllegalArgumentException("app.worker.node-executable inválido");
    }
    if (properties.getTsCli() == null) {
      throw new IllegalArgumentException("app.worker.ts-cli inválido");
    }
    if (properties.getTsMaxOldSpaceSize() <= 0) {
      throw new IllegalArgumentException("app.worker.ts-max-old-space-size inválido");
    }
    if (properties.getTimeout() == null
        || properties.getTimeout().isZero()
        || properties.getTimeout().isNegative()) {
      throw new IllegalArgumentException("app.worker.timeout inválido");
    }
    if (properties.getHeartbeatIntervalMs() <= 0) {
      throw new IllegalArgumentException("app.worker.heartbeat-interval-ms inválido");
    }
    this.properties = properties;
    this.storage = storage;
  }

  public Optional<String> runIfFrontend(
      UUID runId, UUID snapshotId, WorkerProcessRunner.RunMonitor monitor) {
    if (runId == null || snapshotId == null) {
      throw new WorkerException("WORKER_FAILED", "Run ou snapshot ausente");
    }
    Path snapshotDir = storage.snapshotDirectory(snapshotId);
    if (!Files.isDirectory(snapshotDir, LinkOption.NOFOLLOW_LINKS)) {
      throw new WorkerException("WORKER_FAILED", "Snapshot indisponível para o worker");
    }
    Path frontend = snapshotDir.resolve("frontend");
    boolean hasFrontend =
        Files.isDirectory(frontend, LinkOption.NOFOLLOW_LINKS) || hasNestedTsconfig(snapshotDir);
    if (!hasFrontend) return Optional.empty();
    return Optional.of(run(runId, snapshotId, monitor));
  }

  private static boolean hasNestedTsconfig(Path snapshotDir) {
    AtomicBoolean found = new AtomicBoolean(false);
    try {
      Files.walkFileTree(
          snapshotDir,
          EnumSet.noneOf(FileVisitOption.class),
          MAX_FRONTEND_SCAN_DEPTH,
          new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
              if (!dir.equals(snapshotDir)) {
                Path fileName = dir.getFileName();
                if (fileName != null && IGNORED_DIRECTORIES.contains(fileName.toString())) {
                  return FileVisitResult.SKIP_SUBTREE;
                }
                if (Files.isSymbolicLink(dir)) {
                  return FileVisitResult.SKIP_SUBTREE;
                }
              }
              if (Files.exists(dir.resolve("tsconfig.json"), LinkOption.NOFOLLOW_LINKS)) {
                found.set(true);
                return FileVisitResult.TERMINATE;
              }
              return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
              return FileVisitResult.CONTINUE;
            }
          });
    } catch (IOException e) {
      return false;
    }
    return found.get();
  }

  public String run(UUID runId, UUID snapshotId) {
    return run(runId, snapshotId, WorkerProcessRunner.RunMonitor.NOOP);
  }

  public String run(
      UUID runId, UUID snapshotId, WorkerProcessRunner.RunMonitor monitor) {
    if (runId == null || snapshotId == null) {
      throw new WorkerException("WORKER_FAILED", "Run ou snapshot ausente");
    }
    WorkerProcessRunner.RunMonitor effectiveMonitor =
        monitor == null ? WorkerProcessRunner.RunMonitor.NOOP : monitor;
    Path cli = properties.getTsCli().toAbsolutePath().normalize();
    if (!Files.isRegularFile(cli)) {
      throw new WorkerException("WORKER_FAILED", "Worker TypeScript indisponível");
    }
    Path snapshotDir = storage.snapshotDirectory(snapshotId);
    if (!Files.isDirectory(snapshotDir, LinkOption.NOFOLLOW_LINKS)) {
      throw new WorkerException("WORKER_FAILED", "Snapshot indisponível para o worker");
    }
    Path workDir = storage.workerTempDirectory(runId);
    Path output = workDir.resolve("facts.json");
    try {
      if (Files.exists(workDir, LinkOption.NOFOLLOW_LINKS)) storage.deleteTree(workDir);
      Files.createDirectories(workDir);
    } catch (IOException | RuntimeException e) {
      throw new WorkerException("WORKER_FAILED", "Falha ao preparar diretório do worker");
    }
    try {
      if (effectiveMonitor.isCancellationRequested()) {
        throw new RunCancelledException("Análise cancelada");
      }
      ProcessBuilder builder = buildProcess(cli, snapshotDir, workDir, output);
      Process process;
      try {
        process = builder.start();
      } catch (IOException e) {
        throw new WorkerException("WORKER_FAILED", "Falha ao iniciar worker TypeScript");
      }
      try {
        process.getOutputStream().close();
      } catch (IOException ignored) {
        // stdin já fechado/indisponível
      }
      boolean finished = awaitProcess(process, effectiveMonitor);
      if (!finished) {
        throw new WorkerException("WORKER_TIMEOUT", "Tempo limite do worker excedido");
      }
      if (process.exitValue() != 0) {
        throw new WorkerException("WORKER_FAILED", "Worker TypeScript falhou");
      }
      return readFacts(output);
    } finally {
      cleanupWorkDirQuietly(workDir);
    }
  }

  private boolean awaitProcess(
      Process process, WorkerProcessRunner.RunMonitor monitor) {
    long started = System.nanoTime();
    long deadline =
        started + TimeUnit.MILLISECONDS.toNanos(durationMillis(properties.getTimeout()));
    long heartbeatNanos =
        TimeUnit.MILLISECONDS.toNanos(Math.max(1L, properties.getHeartbeatIntervalMs()));
    long nextHeartbeat = started;
    while (true) {
      long now = System.nanoTime();
      if (now >= nextHeartbeat) {
        monitor.heartbeat();
        nextHeartbeat = now + heartbeatNanos;
      }
      if (monitor.isCancellationRequested()) {
        terminate(process);
        throw new RunCancelledException("Análise cancelada");
      }
      long remaining = deadline - System.nanoTime();
      if (remaining <= 0) {
        terminate(process);
        return false;
      }
      long waitMillis =
          Math.max(1L, Math.min(POLL_SLICE_MILLIS, TimeUnit.NANOSECONDS.toMillis(remaining)));
      try {
        if (process.waitFor(waitMillis, TimeUnit.MILLISECONDS)) return true;
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        terminate(process);
        throw new WorkerException("WORKER_FAILED", "Execução do worker interrompida");
      }
    }
  }

  private static void terminate(Process process) {
    process.destroyForcibly();
    try {
      process.waitFor(5, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  ProcessBuilder buildProcess(Path cli, Path snapshotDir, Path workDir, Path output) {
    ProcessBuilder builder =
        new ProcessBuilder(
            nodeCommand(),
            "--max-old-space-size=" + properties.getTsMaxOldSpaceSize(),
            cli.toString(),
            "--root",
            snapshotDir.toString(),
            "--output",
            output.toString());
    builder.directory(workDir.toFile());
    Map<String, String> environment = builder.environment();
    environment.clear();
    environment.put("LANG", "C.UTF-8");
    environment.put("LC_ALL", "C.UTF-8");
    builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
    builder.redirectError(ProcessBuilder.Redirect.DISCARD);
    return builder;
  }

  private String nodeCommand() {
    String configured = properties.getNodeExecutable();
    Path path = Path.of(configured);
    if (path.isAbsolute()) return configured;
    if (configured.contains("/") || configured.contains("\\")) {
      return path.toAbsolutePath().normalize().toString();
    }
    String pathValue = System.getenv("PATH");
    if (pathValue == null || pathValue.isBlank()) return configured;
    for (String entry : pathValue.split(java.io.File.pathSeparator)) {
      if (entry.isBlank()) continue;
      Path candidate = Path.of(entry).resolve(configured);
      if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
        return candidate.toAbsolutePath().normalize().toString();
      }
    }
    return configured;
  }

  static String readFacts(Path output) {
    if (output == null || !Files.isRegularFile(output, LinkOption.NOFOLLOW_LINKS)) {
      throw new WorkerException("WORKER_FAILED", "Saída do worker ausente");
    }
    try {
      if (Files.size(output) > ArtifactStorage.MAX_ARTIFACT_BYTES) {
        throw new WorkerException("ARTIFACT_TOO_LARGE", "Fatos acima do limite");
      }
      return Files.readString(output, StandardCharsets.UTF_8);
    } catch (WorkerException e) {
      throw e;
    } catch (IOException e) {
      throw new WorkerException("WORKER_FAILED", "Falha ao ler saída do worker");
    }
  }

  private static long durationMillis(Duration duration) {
    return Math.max(1L, duration.toMillis());
  }

  private void cleanupWorkDirQuietly(Path workDir) {
    try {
      storage.deleteTree(workDir);
    } catch (RuntimeException e) {
      log.warn(
          "Falha ao limpar diretório temporário do worker TS ({})", e.getClass().getSimpleName());
    }
  }
}
