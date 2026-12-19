package com.mirante.worker.java;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkerCliTest {

  @TempDir Path tempDir;

  @Test
  void helpExitsZeroAndPrintsUsage() {
    RunResult result = run("--help");
    assertThat(result.exit()).isZero();
    assertThat(result.out()).contains("--root").contains("--output");
    assertThat(result.err()).isEmpty();
  }

  @Test
  void writesDeterministicFactsAtomicallyCreatingParentDirectories() throws Exception {
    Path output = tempDir.resolve("nested/out/facts.json");
    Path fixture = TestFixtures.path("spring-demo");

    RunResult first = run("--root", fixture.toString(), "--output", output.toString());

    assertThat(first.exit()).isZero();
    assertThat(first.out()).isEmpty();
    assertThat(first.err()).isEmpty();
    assertThat(output).exists();
    String json = Files.readString(output);
    assertThat(json).isEqualTo(FactsJson.toJson(FactsExtractor.extract(fixture)));
    assertThat(SchemaValidator.facts().validate(new ObjectMapper().readTree(json))).isEmpty();
    assertThat(Files.list(output.getParent()).map(p -> p.getFileName().toString()).toList())
        .containsExactly("facts.json");

    Path output2 = tempDir.resolve("facts2.json");
    RunResult second = run("--root", fixture.toString(), "--output", output2.toString());
    assertThat(second.exit()).isZero();
    assertThat(Files.readString(output2)).isEqualTo(json);

    Files.writeString(output, "stale");
    RunResult overwrite = run("--root", fixture.toString(), "--output", output.toString());
    assertThat(overwrite.exit()).isZero();
    assertThat(Files.readString(output)).isEqualTo(json);
  }

  @Test
  void rejectsUsageErrorsWithExitCodeTwo() {
    String fixture = TestFixtures.path("spring-demo").toString();
    Path output = tempDir.resolve("out.json");
    List<String[]> cases =
        List.of(
            new String[] {},
            new String[] {"--root"},
            new String[] {"--root", fixture},
            new String[] {"--output", output.toString()},
            new String[] {"--output"},
            new String[] {"--root", fixture, "--output", output.toString(), "--bogus"},
            new String[] {"--root", fixture, "--root", fixture, "--output", output.toString()},
            new String[] {"--root", fixture, "--output", output.toString(), "--output", "x"},
            new String[] {"--root", " ", "--output", output.toString()},
            new String[] {"--root", fixture, "--output", " "},
            new String[] {"--root", "bad\u0000path", "--output", output.toString()});
    for (String[] args : cases) {
      RunResult result = run(args);
      assertThat(result.exit()).as("args %s", (Object) args).isEqualTo(WorkerCli.EXIT_USAGE);
      assertThat(result.err()).contains("Uso:");
    }
    assertThat(output).doesNotExist();
  }

  @Test
  void failuresLeaveExistingOutputUntouchedAndNoTempFiles() throws Exception {
    Path output = tempDir.resolve("facts.json");
    Files.writeString(output, "previous");

    RunResult missingRoot =
        run("--root", tempDir.resolve("does-not-exist").toString(), "--output", output.toString());
    assertThat(missingRoot.exit()).isEqualTo(WorkerCli.EXIT_FAILURE);
    assertThat(missingRoot.err()).contains("Raiz inexistente");
    assertThat(Files.readString(output)).isEqualTo("previous");

    Path directoryOutput = Files.createDirectory(tempDir.resolve("output-dir"));
    RunResult outputIsDir =
        run(
            "--root",
            TestFixtures.path("spring-demo").toString(),
            "--output",
            directoryOutput.toString());
    assertThat(outputIsDir.exit()).isEqualTo(WorkerCli.EXIT_FAILURE);
    assertThat(outputIsDir.err()).contains("Falha ao executar worker");
    assertThat(directoryOutput).isDirectory();

    Path blocker = tempDir.resolve("blocker");
    Files.writeString(blocker, "file");
    Path underFile = blocker.resolve("facts.json");
    RunResult parentIsFile =
        run(
            "--root",
            TestFixtures.path("spring-demo").toString(),
            "--output",
            underFile.toString());
    assertThat(parentIsFile.exit()).isEqualTo(WorkerCli.EXIT_FAILURE);
    assertThat(parentIsFile.err()).contains("Falha ao executar worker");
    assertThat(Files.readString(blocker)).isEqualTo("file");

    assertThat(
            Files.list(tempDir)
                .map(p -> p.getFileName().toString())
                .filter(name -> name.endsWith(".tmp"))
                .toList())
        .isEmpty();
  }

  private RunResult run(String... args) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();
    int exit =
        WorkerCli.run(
            args,
            new PrintStream(out, true, StandardCharsets.UTF_8),
            new PrintStream(err, true, StandardCharsets.UTF_8));
    return new RunResult(
        exit,
        out.toString(StandardCharsets.UTF_8),
        err.toString(StandardCharsets.UTF_8));
  }

  private record RunResult(int exit, String out, String err) {}
}
