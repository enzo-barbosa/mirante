package com.mirante.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.StorageProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class WorkerProcessRunnerTest {

  private static final Path WORKER_JAR =
      Path.of("..", "workers", "java", "target", "mirante-java-worker.jar")
          .toAbsolutePath()
          .normalize();
  private static final Path FIXTURE =
      Path.of("..", "workers", "java", "src", "test", "resources", "fixtures", "spring-demo")
          .toAbsolutePath()
          .normalize();

  @TempDir static Path fakeRoot;

  private static Path classesDir;

  @BeforeAll
  static void compileFakeWorkers() throws IOException {
    assertThat(WORKER_JAR).as("jar do worker Java (rode check-worker-java.sh)").isRegularFile();
    assertThat(FIXTURE).isDirectory();
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertThat(compiler).as("compilador Java do JDK atual").isNotNull();
    Path sourcesDir = fakeRoot.resolve("src");
    classesDir = fakeRoot.resolve("classes");
    Files.createDirectories(classesDir);
    Map<String, String> sources =
        Map.of(
            "fake/HangMain.java",
            """
            package fake;
            public class HangMain {
              public static void main(String[] args) throws Exception {
                Thread.sleep(30_000L);
              }
            }
            """,
            "fake/FailMain.java",
            """
            package fake;
            public class FailMain {
              public static void main(String[] args) {
                System.exit(7);
              }
            }
            """,
            "fake/NoOutputMain.java",
            """
            package fake;
            public class NoOutputMain {
              public static void main(String[] args) {}
            }
            """,
            "fake/OversizeMain.java",
            """
            package fake;
            public class OversizeMain {
              public static void main(String[] args) throws Exception {
                String output = null;
                for (int i = 0; i + 1 < args.length; i++) {
                  if ("--output".equals(args[i])) output = args[i + 1];
                }
                try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(output, "rw")) {
                  file.setLength(64L * 1024 * 1024 + 1);
                }
              }
            }
            """,
            "fake/StdinMain.java",
            """
            package fake;
            public class StdinMain {
              public static void main(String[] args) throws Exception {
                if (System.in.read() != -1) System.exit(8);
                String output = null;
                for (int i = 0; i + 1 < args.length; i++) {
                  if ("--output".equals(args[i])) output = args[i + 1];
                }
                java.nio.file.Files.writeString(
                    java.nio.file.Path.of(output), "{\\"stdin\\":true}");
              }
            }
            """);
    List<String> args = new ArrayList<>();
    args.add("-d");
    args.add(classesDir.toString());
    for (Map.Entry<String, String> source : sources.entrySet()) {
      Path file = sourcesDir.resolve(source.getKey());
      Files.createDirectories(file.getParent());
      Files.writeString(file, source.getValue(), StandardCharsets.UTF_8);
      args.add(file.toString());
    }
    int exit = compiler.run(null, null, null, args.toArray(String[]::new));
    assertThat(exit).isZero();
  }

  private static Path fakeJar(String mainClass) throws IOException {
    String simple = mainClass.substring(mainClass.lastIndexOf('.') + 1);
    Path jar = fakeRoot.resolve("jars").resolve(simple + ".jar");
    if (Files.exists(jar)) return jar;
    Files.createDirectories(jar.getParent());
    Manifest manifest = new Manifest();
    manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
    manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, mainClass);
    List<Path> classFiles;
    try (Stream<Path> paths = Files.walk(classesDir)) {
      classFiles = paths.filter(Files::isRegularFile).sorted().toList();
    }
    try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), manifest)) {
      for (Path classFile : classFiles) {
        JarEntry entry = new JarEntry(classesDir.relativize(classFile).toString().replace('\\', '/'));
        out.putNextEntry(entry);
        Files.copy(classFile, out);
        out.closeEntry();
      }
    }
    return jar;
  }

  private static ArtifactStorage storage(Path root) {
    StorageProperties properties = new StorageProperties();
    properties.setRoot(root);
    return new ArtifactStorage(properties);
  }

  private static void copyFixture(Path target) throws IOException {
    try (Stream<Path> paths = Files.walk(FIXTURE)) {
      for (Path source : paths.toList()) {
        Path destination = target.resolve(FIXTURE.relativize(source).toString());
        if (Files.isDirectory(source)) {
          Files.createDirectories(destination);
        } else {
          Files.createDirectories(destination.getParent());
          Files.copy(source, destination);
        }
      }
    }
  }

  private static WorkerProperties properties(Path jar) {
    WorkerProperties properties = new WorkerProperties();
    properties.setJavaJar(jar);
    properties.setTimeout(Duration.ofSeconds(30));
    return properties;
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
  void runsRealWorkerJarOnFixtureAndCleansPreviousAndCurrentTempDirectory(@TempDir Path tempDir)
      throws Exception {
    ArtifactStorage storage = storage(tempDir.resolve("store"));
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    Path snapshot = storage.snapshotDirectory(snapshotId);
    copyFixture(snapshot);
    Path workDir = storage.workerTempDirectory(runId);
    Files.createDirectories(workDir);
    Files.writeString(workDir.resolve("stale.txt"), "stale");

    WorkerProcessRunner runner = new WorkerProcessRunner(properties(WORKER_JAR), storage);
    String factsJson = runner.run(runId, snapshotId);

    JsonNode facts = new ObjectMapper().readTree(factsJson);
    assertThat(facts.path("factsVersion").asString()).isEqualTo("v0");
    assertThat(facts.path("workerId").asString()).isEqualTo("java-analyzer");
    assertThat(facts.path("workerVersion").asString()).isEqualTo("0.1.0");
    assertThat(facts.path("language").asString()).isEqualTo("java");
    assertThat(facts.path("nodes").size()).isGreaterThan(0);
    assertThat(facts.path("edges").size()).isGreaterThan(0);
    assertThat(facts.path("diagnostics").isArray()).isTrue();
    assertThat(workDir).doesNotExist();
    assertThat(snapshot.resolve("pom.xml")).isRegularFile();
  }

  @Test
  void buildProcessUsesFixedArgumentsSanitizedEnvironmentAndDiscardedStreams(@TempDir Path tempDir)
      throws Exception {
    Path jar = tempDir.resolve("worker.jar");
    Path snapshot = tempDir.resolve("snapshot");
    Path workDir = tempDir.resolve("work");
    Path output = workDir.resolve("facts.json");
    WorkerProcessRunner runner = new WorkerProcessRunner(properties(jar), storage(tempDir));

    ProcessBuilder builder = runner.buildProcess(jar, snapshot, workDir, output);

    String javaBin =
        Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name").toLowerCase().contains("win") ? "java.exe" : "java")
            .toString();
    assertThat(builder.command())
        .containsExactly(
            javaBin,
            "-Xmx768m",
            "-jar",
            jar.toString(),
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
    storageProperties.setRoot(fakeRoot.resolve("invalid-config"));
    ArtifactStorage storage = new ArtifactStorage(storageProperties);

    for (String invalidHeap : new String[] {"0m", "768mb", "m", "", null}) {
      WorkerProperties properties = properties(WORKER_JAR);
      properties.setMaxHeap(invalidHeap);
      assertThatThrownBy(() -> new WorkerProcessRunner(properties, storage))
          .isInstanceOf(IllegalArgumentException.class);
    }
    for (Duration invalidTimeout :
        new Duration[] {null, Duration.ZERO, Duration.ofMillis(-1)}) {
      WorkerProperties properties = properties(WORKER_JAR);
      properties.setTimeout(invalidTimeout);
      assertThatThrownBy(() -> new WorkerProcessRunner(properties, storage))
          .isInstanceOf(IllegalArgumentException.class);
    }
    for (long invalidHeartbeat : new long[] {0, -1}) {
      WorkerProperties properties = properties(WORKER_JAR);
      properties.setHeartbeatIntervalMs(invalidHeartbeat);
      assertThatThrownBy(() -> new WorkerProcessRunner(properties, storage))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void missingJarSnapshotOrArgumentsFailBeforeStartingWorker(@TempDir Path tempDir)
      throws Exception {
    ArtifactStorage storage = storage(tempDir.resolve("store"));
    UUID snapshotId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();

    WorkerProcessRunner missingJar =
        new WorkerProcessRunner(properties(tempDir.resolve("missing.jar")), storage);
    expectWorkerError("WORKER_FAILED", () -> missingJar.run(runId, snapshotId));
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();

    WorkerProcessRunner runner = new WorkerProcessRunner(properties(fakeJar("fake.StdinMain")), storage);
    expectWorkerError("WORKER_FAILED", () -> runner.run(runId, snapshotId));
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();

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
    WorkerProcessRunner runner =
        new WorkerProcessRunner(properties(fakeJar("fake.StdinMain")), storage);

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
    WorkerProperties properties = properties(fakeJar("fake.HangMain"));
    properties.setHeartbeatIntervalMs(50);
    WorkerProcessRunner runner = new WorkerProcessRunner(properties, storage);
    java.util.concurrent.atomic.AtomicInteger heartbeats =
        new java.util.concurrent.atomic.AtomicInteger();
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
    WorkerProperties properties = properties(fakeJar("fake.HangMain"));
    properties.setTimeout(Duration.ofMillis(350));
    WorkerProcessRunner runner = new WorkerProcessRunner(properties, storage);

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

    for (String main : new String[] {"fake.FailMain", "fake.NoOutputMain"}) {
      UUID runId = UUID.randomUUID();
      WorkerProcessRunner runner =
          new WorkerProcessRunner(properties(fakeJar(main)), storage);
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
    WorkerProcessRunner runner =
        new WorkerProcessRunner(properties(fakeJar("fake.OversizeMain")), storage);

    expectWorkerError("ARTIFACT_TOO_LARGE", () -> runner.run(runId, snapshotId));
    assertThat(storage.workerTempDirectory(runId)).doesNotExist();
  }

  @Test
  void readFactsAcceptsOnlyRegularFiles(@TempDir Path tempDir) throws Exception {
    Path regular = tempDir.resolve("facts.json");
    Files.writeString(regular, "{}");
    assertThat(WorkerProcessRunner.readFacts(regular)).isEqualTo("{}");

    expectWorkerError("WORKER_FAILED", () -> WorkerProcessRunner.readFacts(null));
    expectWorkerError(
        "WORKER_FAILED", () -> WorkerProcessRunner.readFacts(tempDir.resolve("missing.json")));
    expectWorkerError("WORKER_FAILED", () -> WorkerProcessRunner.readFacts(tempDir));

    Path link = tempDir.resolve("link.json");
    Files.createSymbolicLink(link, regular);
    expectWorkerError("WORKER_FAILED", () -> WorkerProcessRunner.readFacts(link));
  }

  @FunctionalInterface
  private interface ThrowingRunnable {
    void run() throws Exception;
  }
}
