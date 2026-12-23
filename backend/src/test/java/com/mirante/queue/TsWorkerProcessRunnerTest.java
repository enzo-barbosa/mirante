package com.mirante.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.StorageProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class TsWorkerProcessRunnerTest {

  private static final Path TS_CLI =
      Path.of("..", "workers", "ts", "dist", "cli.js").toAbsolutePath().normalize();
  private static final Path TS_FIXTURE =
      Path.of("..", "workers", "ts", "fixtures", "app-snapshot").toAbsolutePath().normalize();

  @TempDir static Path tempRoot;

  @BeforeAll
  static void checkArtifacts() {
    assertThat(TS_CLI).as("CLI do worker TS (rode check-worker-ts.sh)").isRegularFile();
    assertThat(TS_FIXTURE).isDirectory();
  }

  private static ArtifactStorage storage(Path root) {
    StorageProperties properties = new StorageProperties();
    properties.setRoot(root);
    return new ArtifactStorage(properties);
  }

  private static WorkerProperties properties(Path cli) {
    WorkerProperties properties = new WorkerProperties();
    properties.setTsCli(cli);
    properties.setTimeout(Duration.ofSeconds(30));
    return properties;
  }

  private static void copyFixture(Path target) throws IOException {
    try (Stream<Path> paths = Files.walk(TS_FIXTURE)) {
      for (Path source : paths.toList()) {
        Path destination = target.resolve(TS_FIXTURE.relativize(source).toString());
        if (Files.isDirectory(source)) {
          Files.createDirectories(destination);
        } else {
          Files.createDirectories(destination.getParent());
          Files.copy(source, destination);
        }
      }
    }
  }

  private static Path script(Path dir, String name, String body) throws IOException {
    Path file = dir.resolve(name + ".js");
    Files.createDirectories(file.getParent());
    Files.writeString(file, body, StandardCharsets.UTF_8);
    return file;
  }

  private static WorkerException expectWorkerError(String code, ThrowingRunnable action) {
    WorkerException[] holder = new WorkerException[1];
    assertThatThrownBy(action::run)
        .isInstanceOfSatisfying(
            WorkerException.class,
            error -> {
              holder[0] = error;
              assertThat(error.code()).isEqualTo(code);
              assertThat(error.getMessage()).isNotBlank();
            });
    return holder[0];
  }

  @Test
  void runsRealTsWorkerOnFixtureAndCleansTempDirectory(@TempDir Path tempDir) throws Exception {
    ArtifactStorage storage = storage(tempDir.resolve("store"));
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Path snapshot = storage.snapshotDirectory(snapshotId);
    copyFixture(snapshot);
    Path workDir = storage.workerTempDirectory(runId);
    Files.createDirectories(workDir);
    Files.writeString(workDir.resolve("stale.txt"), "stale");

    TsWorkerProcessRunner runner = new TsWorkerProcessRunner(properties(TS_CLI), storage);
    String factsJson = runner.run(runId, snapshotId);

    JsonNode facts = new ObjectMapper().readTree(factsJson);
    assertThat(facts.path("factsVersion").asString()).isEqualTo("v0");
    assertThat(facts.path("workerId").asString()).isEqualTo("ts-analyzer");
    assertThat(facts.path("workerVersion").asString()).isEqualTo("0.1.0");
    assertThat(facts.path("language").asString()).isEqualTo("typescript");
    assertThat(facts.path("nodes").size()).isEqualTo(9);
    assertThat(facts.path("edges").size()).isEqualTo(3);
    assertThat(facts.path("httpCalls").size()).isEqualTo(5);
    assertThat(workDir).doesNotExist();
    assertThat(snapshot.resolve("frontend/tsconfig.json")).isRegularFile();
  }

  @Test
  void runIfFrontendSkipsJavaOnlyAndRunsWhenFrontendWorkspaceExists(@TempDir Path tempDir)
      throws Exception {
    ArtifactStorage storage = storage(tempDir.resolve("store"));
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Path snapshot = storage.snapshotDirectory(snapshotId);
    Files.createDirectories(snapshot.resolve("src/main/java"));
    Files.writeString(snapshot.resolve("pom.xml"), "<project/>");
    TsWorkerProcessRunner runner = new TsWorkerProcessRunner(properties(TS_CLI), storage);

    assertThat(runner.runIfFrontend(runId, snapshotId, WorkerProcessRunner.RunMonitor.NOOP))
        .isEmpty();
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();

    Files.createDirectories(snapshot.resolve("frontend"));
    Optional<String> frontendFacts =
        runner.runIfFrontend(runId, snapshotId, WorkerProcessRunner.RunMonitor.NOOP);
    assertThat(frontendFacts).isPresent();
    assertThat(new ObjectMapper().readTree(frontendFacts.orElseThrow()).path("workerId").asString())
        .isEqualTo("ts-analyzer");
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();

    UUID rootSnapshotId = UUID.randomUUID();
    Path rootSnapshot = storage.snapshotDirectory(rootSnapshotId);
    Files.createDirectories(rootSnapshot);
    Files.writeString(rootSnapshot.resolve("tsconfig.json"), "{\"include\":[]}");
    Optional<String> rootFacts =
        runner.runIfFrontend(
            UUID.randomUUID(), rootSnapshotId, WorkerProcessRunner.RunMonitor.NOOP);
    assertThat(rootFacts).isPresent();
    assertThat(new ObjectMapper().readTree(rootFacts.orElseThrow()).path("factsVersion").asString())
        .isEqualTo("v0");
  }

  @Test
  void runIfFrontendDetectsNestedTsconfigWorkspace(@TempDir Path tempDir) throws Exception {
    ArtifactStorage storage = storage(tempDir.resolve("store"));
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Path snapshot = storage.snapshotDirectory(snapshotId);
    Files.createDirectories(snapshot.resolve("node_modules/pkg"));
    Files.writeString(
        snapshot.resolve("node_modules/pkg/tsconfig.json"),
        "{\"include\":[]}",
        StandardCharsets.UTF_8);
    TsWorkerProcessRunner runner = new TsWorkerProcessRunner(properties(TS_CLI), storage);

    assertThat(runner.runIfFrontend(runId, snapshotId, WorkerProcessRunner.RunMonitor.NOOP))
        .isEmpty();

    Files.createDirectories(snapshot.resolve("apps/web"));
    Files.writeString(
        snapshot.resolve("apps/web/tsconfig.json"),
        "{\"include\":[]}",
        StandardCharsets.UTF_8);
    Optional<String> facts =
        runner.runIfFrontend(runId, snapshotId, WorkerProcessRunner.RunMonitor.NOOP);
    assertThat(facts).isPresent();
    assertThat(new ObjectMapper().readTree(facts.orElseThrow()).path("factsVersion").asString())
        .isEqualTo("v0");
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();
  }

  @Test
  void buildProcessUsesFixedArgumentsSanitizedEnvironmentAndDiscardedStreams(@TempDir Path tempDir)
      throws Exception {
    Path cli = tempDir.resolve("cli.js");
    Path snapshot = tempDir.resolve("snapshot");
    Path workDir = tempDir.resolve("work");
    Path output = workDir.resolve("facts.json");
    WorkerProperties properties = properties(cli);
    properties.setTsMaxOldSpaceSize(512);
    TsWorkerProcessRunner runner = new TsWorkerProcessRunner(properties, storage(tempDir));

    ProcessBuilder builder = runner.buildProcess(cli, snapshot, workDir, output);

    assertThat(builder.command().get(0)).endsWith("node");
    assertThat(builder.command())
        .containsExactly(
            builder.command().get(0),
            "--max-old-space-size=512",
            cli.toString(),
            "--root",
            snapshot.toString(),
            "--output",
            output.toString());
    assertThat(builder.directory()).isEqualTo(workDir.toFile());
    assertThat(builder.environment())
        .hasSize(2)
        .containsEntry("LANG", "C.UTF-8")
        .containsEntry("LC_ALL", "C.UTF-8")
        .doesNotContainKey("PATH")
        .doesNotContainKey("HOME");
    assertThat(builder.redirectOutput()).isEqualTo(ProcessBuilder.Redirect.DISCARD);
    assertThat(builder.redirectError()).isEqualTo(ProcessBuilder.Redirect.DISCARD);
  }

  @Test
  void rejectsInvalidConfiguration() {
    StorageProperties storageProperties = new StorageProperties();
    storageProperties.setRoot(tempRoot.resolve("invalid-config"));
    ArtifactStorage storage = new ArtifactStorage(storageProperties);

    for (String invalidNode : new String[] {"", " ", null}) {
      WorkerProperties properties = properties(TS_CLI);
      properties.setNodeExecutable(invalidNode);
      assertThatThrownBy(() -> new TsWorkerProcessRunner(properties, storage))
          .isInstanceOf(IllegalArgumentException.class);
    }
    WorkerProperties nullCli = properties(TS_CLI);
    nullCli.setTsCli(null);
    assertThatThrownBy(() -> new TsWorkerProcessRunner(nullCli, storage))
        .isInstanceOf(IllegalArgumentException.class);
    for (int invalidHeap : new int[] {0, -1}) {
      WorkerProperties properties = properties(TS_CLI);
      properties.setTsMaxOldSpaceSize(invalidHeap);
      assertThatThrownBy(() -> new TsWorkerProcessRunner(properties, storage))
          .isInstanceOf(IllegalArgumentException.class);
    }
    for (Duration invalidTimeout :
        new Duration[] {null, Duration.ZERO, Duration.ofMillis(-1)}) {
      WorkerProperties properties = properties(TS_CLI);
      properties.setTimeout(invalidTimeout);
      assertThatThrownBy(() -> new TsWorkerProcessRunner(properties, storage))
          .isInstanceOf(IllegalArgumentException.class);
    }
    for (long invalidHeartbeat : new long[] {0, -1}) {
      WorkerProperties properties = properties(TS_CLI);
      properties.setHeartbeatIntervalMs(invalidHeartbeat);
      assertThatThrownBy(() -> new TsWorkerProcessRunner(properties, storage))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void missingCliSnapshotOrArgumentsFailBeforeStartingWorker(@TempDir Path tempDir)
      throws Exception {
    ArtifactStorage storage = storage(tempDir.resolve("store"));
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();

    ArtifactStorage otherStorage = storage(tempDir.resolve("store-other"));
    TsWorkerProcessRunner missingCli =
        new TsWorkerProcessRunner(properties(tempDir.resolve("missing.js")), otherStorage);
    expectWorkerError("WORKER_FAILED", () -> missingCli.run(runId, snapshotId));
    assertThat(otherStorage.workerTempDirectory(runId)).doesNotExist();

    TsWorkerProcessRunner runner = new TsWorkerProcessRunner(properties(TS_CLI), storage);
    expectWorkerError("WORKER_FAILED", () -> runner.run(runId, snapshotId));
    expectWorkerError(
        "WORKER_FAILED",
        () ->
            runner.runIfFrontend(
                runId, snapshotId, WorkerProcessRunner.RunMonitor.NOOP));

    Files.createDirectories(storage.snapshotDirectory(snapshotId));
    expectWorkerError("WORKER_FAILED", () -> runner.run(null, snapshotId));
    expectWorkerError("WORKER_FAILED", () -> runner.run(runId, null));
  }

  @Test
  void closesStdinDiscardsNoiseAndReturnsOutput(@TempDir Path tempDir) throws Exception {
    ArtifactStorage storage = storage(tempDir.resolve("store"));
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Files.createDirectories(storage.snapshotDirectory(snapshotId));
    Path cli =
        script(
            tempDir,
            "stdin",
            """
            const fs = require('node:fs');
            const chunks = [];
            process.stdin.on('data', (chunk) => chunks.push(chunk));
            process.stdin.on('end', () => {
              const args = process.argv.slice(2);
              const output = args[args.indexOf('--output') + 1];
              process.stdout.write('noise-out');
              process.stderr.write('noise-err');
              fs.writeFileSync(output, JSON.stringify({stdin: chunks.length === 0}));
            });
            """);
    TsWorkerProcessRunner runner = new TsWorkerProcessRunner(properties(cli), storage);

    assertThat(runner.run(runId, snapshotId)).isEqualTo("{\"stdin\":true}");
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();
  }

  @Test
  void cancellationKillsProcessRecordsHeartbeatsAndCleansTemp(@TempDir Path tempDir)
      throws Exception {
    ArtifactStorage storage = storage(tempDir.resolve("store"));
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Files.createDirectories(storage.snapshotDirectory(snapshotId));
    Path cli = script(tempDir, "hang", "setTimeout(() => {}, 30_000);");
    WorkerProperties properties = properties(cli);
    properties.setHeartbeatIntervalMs(50);
    TsWorkerProcessRunner runner = new TsWorkerProcessRunner(properties, storage);
    AtomicInteger heartbeats = new AtomicInteger();
    WorkerProcessRunner.RunMonitor monitor =
        new WorkerProcessRunner.RunMonitor() {
          @Override
          public void heartbeat() {
            heartbeats.incrementAndGet();
          }

          @Override
          public boolean isCancellationRequested() {
            return heartbeats.get() >= 2;
          }
        };

    long start = System.nanoTime();
    assertThatThrownBy(() -> runner.run(runId, snapshotId, monitor))
        .isInstanceOf(RunCancelledException.class);
    long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
    assertThat(heartbeats.get()).isGreaterThanOrEqualTo(2);
    assertThat(elapsedMillis).isLessThan(5_000);
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();
  }

  @Test
  void timeoutKillsProcessAndMapsToWorkerTimeout(@TempDir Path tempDir) throws Exception {
    ArtifactStorage storage = storage(tempDir.resolve("store"));
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Files.createDirectories(storage.snapshotDirectory(snapshotId));
    Path cli = script(tempDir, "hang-timeout", "setTimeout(() => {}, 30_000);");
    WorkerProperties properties = properties(cli);
    properties.setTimeout(Duration.ofMillis(350));
    TsWorkerProcessRunner runner = new TsWorkerProcessRunner(properties, storage);

    long start = System.nanoTime();
    expectWorkerError("WORKER_TIMEOUT", () -> runner.run(runId, snapshotId));
    long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
    assertThat(elapsedMillis).isLessThan(5_000);
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();
  }

  @Test
  void nonZeroExitAndMissingOutputMapToWorkerFailed(@TempDir Path tempDir) throws Exception {
    ArtifactStorage storage = storage(tempDir.resolve("store"));
    UUID snapshotId = UUID.randomUUID();
    Files.createDirectories(storage.snapshotDirectory(snapshotId));
    Path fail = script(tempDir, "fail", "process.exit(7);");
    Path noOutput = script(tempDir, "no-output", "");

    for (Path cli : new Path[] {fail, noOutput}) {
      UUID runId = UUID.randomUUID();
      TsWorkerProcessRunner runner = new TsWorkerProcessRunner(properties(cli), storage);
      expectWorkerError("WORKER_FAILED", () -> runner.run(runId, snapshotId));
      assertThat(storage.workerTempDirectory(runId)).doesNotExist();
    }
  }

  @Test
  void outputAboveLimitMapsToArtifactTooLarge(@TempDir Path tempDir) throws Exception {
    ArtifactStorage storage = storage(tempDir.resolve("store"));
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Files.createDirectories(storage.snapshotDirectory(snapshotId));
    Path cli =
        script(
            tempDir,
            "oversize",
            """
            const fs = require('node:fs');
            const args = process.argv.slice(2);
            const output = args[args.indexOf('--output') + 1];
            const fd = fs.openSync(output, 'w');
            fs.ftruncateSync(fd, 64 * 1024 * 1024 + 1);
            fs.closeSync(fd);
            """);
    TsWorkerProcessRunner runner = new TsWorkerProcessRunner(properties(cli), storage);

    expectWorkerError("ARTIFACT_TOO_LARGE", () -> runner.run(runId, snapshotId));
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();
  }

  @Test
  void readFactsAcceptsOnlyRegularUtf8Files(@TempDir Path tempDir) throws Exception {
    Path regular = tempDir.resolve("facts.json");
    Files.writeString(regular, "{}");
    assertThat(TsWorkerProcessRunner.readFacts(regular)).isEqualTo("{}");

    expectWorkerError("WORKER_FAILED", () -> TsWorkerProcessRunner.readFacts(null));
    expectWorkerError(
        "WORKER_FAILED", () -> TsWorkerProcessRunner.readFacts(tempDir.resolve("missing.json")));
    expectWorkerError("WORKER_FAILED", () -> TsWorkerProcessRunner.readFacts(tempDir));

    Path link = tempDir.resolve("link.json");
    Files.createSymbolicLink(link, regular);
    expectWorkerError("WORKER_FAILED", () -> TsWorkerProcessRunner.readFacts(link));

    Path invalidUtf8 = tempDir.resolve("invalid.json");
    Files.write(invalidUtf8, new byte[] {(byte) 0xff, (byte) 0xfe});
    expectWorkerError("WORKER_FAILED", () -> TsWorkerProcessRunner.readFacts(invalidUtf8));
  }

  @Test
  void runIfFrontendRootCheckDoesNotTreatSymlinkDirectoryAsFrontend(@TempDir Path tempDir)
      throws Exception {
    ArtifactStorage storage = storage(tempDir.resolve("store"));
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Path snapshot = storage.snapshotDirectory(snapshotId);
    Path target = tempDir.resolve("outside");
    Files.createDirectories(target);
    Files.createDirectories(snapshot);
    Files.createSymbolicLink(snapshot.resolve("frontend"), target);
    TsWorkerProcessRunner runner = new TsWorkerProcessRunner(properties(TS_CLI), storage);

    assertThat(runner.runIfFrontend(runId, snapshotId, WorkerProcessRunner.RunMonitor.NOOP))
        .isEqualTo(Optional.empty());
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();
  }

  @FunctionalInterface
  private interface ThrowingRunnable {
    void run() throws Exception;
  }
}
