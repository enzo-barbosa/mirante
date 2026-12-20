package com.mirante.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.StorageProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

class EvidenceSnippetServiceTest {

  @TempDir Path tempDir;
  private Path storageRoot;
  private Path outside;
  private ApiQueryRepository repository;
  private EvidenceSnippetService service;
  private final UUID runId = UUID.randomUUID();
  private final UUID snapshotId = UUID.randomUUID();
  private Path snapshotDir;

  @BeforeEach
  void setUp() throws IOException {
    storageRoot = tempDir.resolve("storage");
    outside = tempDir.resolve("outside");
    Files.createDirectories(storageRoot);
    Files.createDirectories(outside);
    snapshotDir = storageRoot.resolve("snapshots").resolve(snapshotId.toString());
    Files.createDirectories(snapshotDir);

    StorageProperties properties = new StorageProperties();
    properties.setRoot(storageRoot);
    repository = mock(ApiQueryRepository.class);
    service = new EvidenceSnippetService(repository, new ArtifactStorage(properties));
  }

  @Test
  void returnsContextWindow() throws IOException {
    write("src/Foo.java", numberedLines(20));
    stub("src/Foo.java", 5, 6);

    ApiDtos.Snippet snippet = service.snippet(runId, "ev-1", 2, 10);

    assertThat(snippet.evidenceId()).isEqualTo("ev-1");
    assertThat(snippet.path()).isEqualTo("src/Foo.java");
    assertThat(snippet.fromLine()).isEqualTo(3);
    assertThat(snippet.toLine()).isEqualTo(8);
    assertThat(snippet.truncated()).isFalse();
    assertThat(snippet.lines()).hasSize(6);
    assertThat(snippet.lines().get(0)).isEqualTo(new ApiDtos.SnippetLine(3, "linha 3"));
    assertThat(snippet.lines().get(5)).isEqualTo(new ApiDtos.SnippetLine(8, "linha 8"));
  }

  @Test
  void startsAtEvidenceLineWhenMaxLinesIsExceeded() throws IOException {
    write("src/Foo.java", numberedLines(20));
    stub("src/Foo.java", 8, 15);

    ApiDtos.Snippet snippet = service.snippet(runId, "ev-1", 1, 4);

    assertThat(snippet.fromLine()).isEqualTo(8);
    assertThat(snippet.toLine()).isEqualTo(11);
    assertThat(snippet.truncated()).isTrue();
    assertThat(snippet.lines())
        .containsExactly(
            new ApiDtos.SnippetLine(8, "linha 8"),
            new ApiDtos.SnippetLine(9, "linha 9"),
            new ApiDtos.SnippetLine(10, "linha 10"),
            new ApiDtos.SnippetLine(11, "linha 11"));
  }

  @Test
  void capsSnippetTextAt64KibWithoutSplittingUtf8CodePoint() throws IOException {
    write("src/Emoji.java", "😀".repeat(20_000));
    stub("src/Emoji.java", 1, 1);

    ApiDtos.Snippet snippet = service.snippet(runId, "ev-1", 0, 10);

    assertThat(snippet.truncated()).isTrue();
    assertThat(snippet.lines()).hasSize(1);
    String text = snippet.lines().get(0).text();
    assertThat(text.getBytes(StandardCharsets.UTF_8)).hasSize(EvidenceSnippetService.MAX_SNIPPET_TEXT_BYTES);
    assertThat(text.codePointCount(0, text.length()))
        .isEqualTo(EvidenceSnippetService.MAX_SNIPPET_TEXT_BYTES / 4);
    assertThat(text).doesNotContain("\uFFFD");
  }

  @Test
  void capsTextBytesAcrossMultipleLines() throws IOException {
    write("src/Long.java", "a".repeat(40_000) + "\n" + "b".repeat(40_000) + "\n");
    stub("src/Long.java", 1, 2);

    ApiDtos.Snippet snippet = service.snippet(runId, "ev-1", 0, 10);

    assertThat(snippet.truncated()).isTrue();
    assertThat(snippet.toLine()).isEqualTo(2);
    assertThat(snippet.lines()).hasSize(2);
    assertThat(snippet.lines().get(0).text()).hasSize(40_000);
    assertThat(snippet.lines().get(1).text()).hasSize(25_536);
    int totalBytes =
        snippet.lines().stream()
            .mapToInt(line -> line.text().getBytes(StandardCharsets.UTF_8).length)
            .sum();
    assertThat(totalBytes).isEqualTo(EvidenceSnippetService.MAX_SNIPPET_TEXT_BYTES);
  }

  @ParameterizedTest
  @ValueSource(strings = {"../outside.txt", "/etc/hosts", "a/../../outside.txt", "..\\outside.txt", "a//b"})
  void rejectsInvalidRelativeEvidencePaths(String evidencePath) throws IOException {
    Files.writeString(outside.resolve("outside.txt"), "segredo");
    stub(evidencePath, 1, 1);

    assertSourceNotFound(() -> service.snippet(runId, "ev-1", 1, 10));
  }

  @Test
  void rejectsSymlinkEscapingSnapshotOrStorageRoot() throws IOException {
    Files.writeString(outside.resolve("secret.txt"), "secret");
    Path link = snapshotDir.resolve("link.txt");
    boolean symlinkCreated;
    try {
      Files.createSymbolicLink(link, outside.resolve("secret.txt"));
      symlinkCreated = true;
    } catch (UnsupportedOperationException | IOException e) {
      symlinkCreated = false;
    }
    assumeTrue(symlinkCreated, "symlinks indisponíveis");
    stub("link.txt", 1, 1);
    assertSourceNotFound(() -> service.snippet(runId, "ev-1", 0, 10));

    Path evilSnapshotRoot = storageRoot.resolve("snapshots").resolve("evil");
    try {
      Files.createSymbolicLink(evilSnapshotRoot, outside);
    } catch (UnsupportedOperationException | IOException e) {
      assumeTrue(false, "symlinks indisponíveis");
    }
    stub("secret.txt", 1, 1);
    when(repository.snapshotRoot(runId)).thenReturn(Optional.of("snapshots/evil"));
    assertSourceNotFound(() -> service.snippet(runId, "ev-1", 0, 10));
  }

  @Test
  void rejectsMissingOversizedInvalidUtf8AndOutOfRangeSources() throws IOException {
    stub("src/Foo.java", 1, 1);
    assertSourceNotFound(() -> service.snippet(runId, "ev-1", 0, 10));

    Path file = snapshotDir.resolve("src/Foo.java");
    Files.createDirectories(file.getParent());
    Files.writeString(file, "linha 1\nlinha 2\n");
    Files.write(file, new byte[1024 * 1024 + 1]);
    assertSourceNotFound(() -> service.snippet(runId, "ev-1", 0, 10));

    Files.write(file, new byte[] {(byte) 0xC3, 0x28});
    assertSourceNotFound(() -> service.snippet(runId, "ev-1", 0, 10));

    Files.writeString(file, "linha 1\nlinha 2\n");
    stub("src/Foo.java", 5, 5);
    assertSourceNotFound(() -> service.snippet(runId, "ev-1", 0, 10));
    stub("src/Foo.java", 2, 1);
    assertSourceNotFound(() -> service.snippet(runId, "ev-1", 0, 10));
    stub("src/Foo.java", 0, 1);
    assertSourceNotFound(() -> service.snippet(runId, "ev-1", 0, 10));

    Files.createDirectories(snapshotDir.resolve("dir"));
    stub("dir", 1, 1);
    assertSourceNotFound(() -> service.snippet(runId, "ev-1", 0, 10));

    stub("src/Foo.java", 1, 1);
    when(repository.snapshotRoot(runId)).thenReturn(Optional.empty());
    assertSourceNotFound(() -> service.snippet(runId, "ev-1", 0, 10));
  }

  @Test
  void missingEvidenceIsReportedBeforeReadingSnapshot() {
    when(repository.evidence(runId, "ev-missing")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.snippet(runId, "ev-missing", 0, 10))
        .isInstanceOfSatisfying(
            ApiException.class,
            error -> {
              assertThat(error.status()).isEqualTo(HttpStatus.NOT_FOUND);
              assertThat(error.code()).isEqualTo("EVIDENCE_NOT_FOUND");
            });
  }

  private void stub(String path, int startLine, int endLine) {
    when(repository.snapshotRoot(runId))
        .thenReturn(Optional.of("snapshots/" + snapshotId));
    when(repository.evidence(runId, "ev-1"))
        .thenReturn(
            Optional.of(
                new ApiQueryRepository.EvidenceRow(
                    "ev-1",
                    path,
                    startLine,
                    1,
                    endLine,
                    1,
                    "code",
                    "adapter",
                    "java-analyzer",
                    "0.1.0",
                    null)));
  }

  private void write(String relative, String content) throws IOException {
    Path file = snapshotDir.resolve(relative);
    Files.createDirectories(file.getParent());
    Files.writeString(file, content, StandardCharsets.UTF_8);
  }

  private static String numberedLines(int count) {
    StringBuilder out = new StringBuilder();
    for (int line = 1; line <= count; line++) {
      out.append("linha ").append(line).append('\n');
    }
    return out.toString();
  }

  private static void assertSourceNotFound(ThrowingCall call) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            ApiException.class,
            error -> {
              assertThat(error.status()).isEqualTo(HttpStatus.NOT_FOUND);
              assertThat(error.code()).isEqualTo("EVIDENCE_SOURCE_NOT_FOUND");
            });
  }

  @FunctionalInterface
  private interface ThrowingCall {
    void run();
  }
}
