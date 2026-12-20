package com.mirante.queue;

import com.mirante.persistence.ArtifactStorage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Executa o worker Java em subprocesso isolado: sem shell, ambiente limpo, timeouts e tetos. */
@Service
public class WorkerProcessRunner {

  public interface RunMonitor {
    RunMonitor NOOP =
        new RunMonitor() {
          @Override
          public void heartbeat() {}

          @Override
          public boolean isCancellationRequested() {
            return false;
          }
        };

    void heartbeat();

    boolean isCancellationRequested();
  }

  private static final Logger log = LoggerFactory.getLogger(WorkerProcessRunner.class);
  private static final Pattern MAX_HEAP = Pattern.compile("^[1-9][0-9]{0,4}[mMgG]$");
  private static final long POLL_SLICE_MILLIS = 250L;

  private final WorkerProperties properties;
  private final ArtifactStorage storage;

  public WorkerProcessRunner(WorkerProperties properties, ArtifactStorage storage) {
    if (properties.getMaxHeap() == null || !MAX_HEAP.matcher(properties.getMaxHeap()).matches()) {
      throw new IllegalArgumentException("app.worker.max-heap inválido");
    }
    if (properties.getTimeout() == null || properties.getTimeout().isZero()
        || properties.getTimeout().isNegative()) {
      throw new IllegalArgumentException("app.worker.timeout inválido");
    }
    if (properties.getHeartbeatIntervalMs() <= 0) {
      throw new IllegalArgumentException("app.worker.heartbeat-interval-ms inválido");
    }
    this.properties = properties;
    this.storage = storage;
  }

  public String run(UUID runId, UUID snapshotId) {
    return run(runId, snapshotId, RunMonitor.NOOP);
  }

  public String run(UUID runId, UUID snapshotId, RunMonitor monitor) {
    if (runId == null || snapshotId == null) {
      throw new WorkerException("WORKER_FAILED", "Run ou snapshot ausente");
    }
    RunMonitor effectiveMonitor = monitor == null ? RunMonitor.NOOP : monitor;
    Path jar = properties.getJavaJar().toAbsolutePath().normalize();
    if (!Files.isRegularFile(jar)) {
      throw new WorkerException("WORKER_FAILED", "Worker Java indisponível");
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
      ProcessBuilder builder = buildProcess(jar, snapshotDir, workDir, output);
      Process process;
      try {
        process = builder.start();
      } catch (IOException e) {
        throw new WorkerException("WORKER_FAILED", "Falha ao iniciar worker Java");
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
        throw new WorkerException("WORKER_FAILED", "Worker Java falhou");
      }
      return readFacts(output);
    } finally {
      cleanupWorkDirQuietly(workDir);
    }
  }

  private boolean awaitProcess(Process process, RunMonitor monitor) {
    long started = System.nanoTime();
    long deadline = started + TimeUnit.MILLISECONDS.toNanos(durationMillis(properties.getTimeout()));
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

  ProcessBuilder buildProcess(Path jar, Path snapshotDir, Path workDir, Path output) {
    Path javaExecutable = javaExecutable();
    ProcessBuilder builder =
        new ProcessBuilder(
            javaExecutable.toString(),
            "-Xmx" + properties.getMaxHeap(),
            "-jar",
            jar.toString(),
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

  private static Path javaExecutable() {
    boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
    return Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java");
  }

  private static long durationMillis(Duration duration) {
    return Math.max(1L, duration.toMillis());
  }

  private void cleanupWorkDirQuietly(Path workDir) {
    try {
      storage.deleteTree(workDir);
    } catch (RuntimeException e) {
      log.warn("Falha ao limpar diretório temporário do worker ({})", e.getClass().getSimpleName());
    }
  }
}
