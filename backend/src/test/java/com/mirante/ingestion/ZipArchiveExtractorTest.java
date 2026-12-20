package com.mirante.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ZipArchiveExtractorTest {

  @TempDir Path tempDir;
  private final ZipArchiveExtractor extractor = new ZipArchiveExtractor();

  @Test
  void extractsSafeFilesAndDirectories() throws IOException {
    Path zip =
        writeZip(
            "safe.zip",
            out -> {
              addEntry(out, "src/", new byte[0], 0040755);
              addFile(out, "src/Foo.java", "classe Foo".getBytes(StandardCharsets.UTF_8));
              addFile(out, "pom.xml", "<project/>".getBytes(StandardCharsets.UTF_8));
              addFile(out, "empty.txt", new byte[0]);
            });
    Path destination = newDirectory("safe-out");

    ZipArchiveExtractor.ExtractionResult result =
        extractor.extract(zip, destination, new IngestionProperties());

    assertThat(result.files()).isEqualTo(3);
    assertThat(result.diagnostics()).isEmpty();
    assertThat(result.extractedBytes()).isEqualTo("classe Foo".length() + "<project/>".length());
    assertThat(Files.readString(destination.resolve("src/Foo.java")))
        .isEqualTo("classe Foo");
    assertThat(Files.readString(destination.resolve("pom.xml"))).isEqualTo("<project/>");
    assertThat(destination.resolve("empty.txt")).isEmptyFile();
  }

  @Test
  void rejectsUnsafePathsAndSpecialEntries() throws IOException {
    List<String> unsafeNames =
        List.of(
            "../evil.txt",
            "/abs.txt",
            "a/../../evil.txt",
            "a/./b.txt",
            "a//b.txt",
            "a:stream.txt");
    for (String name : unsafeNames) {
      Path zip = writeZip("unsafe.zip", out -> addFile(out, name, new byte[] {1}));
      assertFailure(zip, new IngestionProperties(), "UNSAFE_ARCHIVE_ENTRY");
    }

    Path normalizedBackslash =
        writeZip("backslash-source.zip", out -> addFile(out, "a/b.txt", new byte[] {1}));
    byte[] bytes = Files.readAllBytes(normalizedBackslash);
    byte[] from = "a/b.txt".getBytes(StandardCharsets.UTF_8);
    byte[] to = "a\\b.txt".getBytes(StandardCharsets.UTF_8);
    int replaced = 0;
    for (int i = 0; i <= bytes.length - from.length; i++) {
      boolean matches = true;
      for (int j = 0; j < from.length; j++) {
        if (bytes[i + j] != from[j]) {
          matches = false;
          break;
        }
      }
      if (matches) {
        System.arraycopy(to, 0, bytes, i, to.length);
        replaced++;
        i += from.length - 1;
      }
    }
    assertThat(replaced).isGreaterThanOrEqualTo(2);
    Path rawBackslash = tempDir.resolve("raw-backslash.zip");
    Files.write(rawBackslash, bytes);
    assertFailure(rawBackslash, new IngestionProperties(), "UNSAFE_ARCHIVE_ENTRY");

    Path symlink =
        writeZip(
            "symlink.zip",
            out -> addEntry(out, "link.txt", "destino".getBytes(StandardCharsets.UTF_8), 0120777));
    assertFailure(symlink, new IngestionProperties(), "UNSAFE_ARCHIVE_ENTRY");

    Path special =
        writeZip("special.zip", out -> addEntry(out, "fifo", new byte[0], 0010644));
    assertFailure(special, new IngestionProperties(), "UNSAFE_ARCHIVE_ENTRY");
  }

  @Test
  void rejectsInvalidCorruptAndTruncatedZip() throws IOException {
    Path random = tempDir.resolve("random.zip");
    Files.write(random, new byte[] {1, 2, 3, 4, 5});
    assertFailure(random, new IngestionProperties(), "ZIP_INVALID");

    Path empty = tempDir.resolve("empty.zip");
    Files.write(empty, new byte[0]);
    assertFailure(empty, new IngestionProperties(), "ZIP_INVALID");

    Path valid = writeZip("truncated.zip", out -> addFile(out, "Foo.java", new byte[100]));
    byte[] bytes = Files.readAllBytes(valid);
    Path truncated = tempDir.resolve("truncated-cut.zip");
    Files.write(truncated, java.util.Arrays.copyOf(bytes, bytes.length / 2));
    assertFailure(truncated, new IngestionProperties(), "ZIP_INVALID");
  }

  @Test
  void enforcesFileCountAndExtractedSizeAndCompressionRatio() throws IOException {
    IngestionProperties maxFiles = new IngestionProperties();
    maxFiles.setMaxFiles(2);
    Path threeFiles =
        writeZip(
            "three.zip",
            out -> {
              addFile(out, "a.txt", new byte[] {1});
              addFile(out, "b.txt", new byte[] {1});
              addFile(out, "c.txt", new byte[] {1});
            });
    assertFailure(threeFiles, maxFiles, "FILE_LIMIT_EXCEEDED");

    IngestionProperties smallTotal = new IngestionProperties();
    smallTotal.setMaxExtractedBytes(10);
    smallTotal.setMaxFileBytes(100);
    smallTotal.setMaxCompressionRatio(100000);
    Path twentyBytes = writeZip("twenty.zip", out -> addFile(out, "a.txt", new byte[20]));
    assertFailure(twentyBytes, smallTotal, "EXTRACTED_SIZE_EXCEEDED");

    IngestionProperties ratio = new IngestionProperties();
    ratio.setMaxFileBytes(1_000_000);
    ratio.setMaxExtractedBytes(1_000_000);
    Path bomb = writeZip("bomb.zip", out -> addFile(out, "zeros.txt", new byte[200_000]));
    assertFailure(bomb, ratio, "COMPRESSION_RATIO_EXCEEDED");
  }

  @Test
  void ignoresLargeFilesAndNestedZipWithDiagnostics() throws IOException {
    IngestionProperties limits = new IngestionProperties();
    limits.setMaxFileBytes(10);
    limits.setMaxExtractedBytes(1000);
    limits.setMaxCompressionRatio(100000);
    byte[] zipMagic = new byte[] {'P', 'K', 3, 4, 0, 0};
    Path zip =
        writeZip(
            "mix.zip",
            out -> {
              addFile(out, "small.txt", "ok".getBytes(StandardCharsets.UTF_8));
              addFile(out, "empty.txt", new byte[0]);
              addFile(out, "big.txt", "12345678901".getBytes(StandardCharsets.UTF_8));
              addFile(out, "inner.zip", "not-important".getBytes(StandardCharsets.UTF_8));
              addFile(out, "renamed.bin", zipMagic);
            });
    Path destination = newDirectory("mix-out");

    ZipArchiveExtractor.ExtractionResult result = extractor.extract(zip, destination, limits);

    assertThat(result.files()).isEqualTo(2);
    assertThat(result.diagnostics())
        .extracting(ZipArchiveExtractor.Diagnostic::code)
        .containsExactly("FILE_TOO_LARGE", "NESTED_ARCHIVE_IGNORED", "NESTED_ARCHIVE_IGNORED");
    assertThat(result.diagnostics().get(0).path()).isEqualTo("big.txt");
    assertThat(result.diagnostics().get(0).details())
        .containsEntry("maxBytes", 10L)
        .containsEntry("sizeBytes", 11L);
    assertThat(destination.resolve("small.txt")).hasContent("ok");
    assertThat(destination.resolve("empty.txt")).isEmptyFile();
    assertThat(destination.resolve("big.txt")).doesNotExist();
    assertThat(destination.resolve("inner.zip")).doesNotExist();
    assertThat(destination.resolve("renamed.bin")).doesNotExist();
  }

  private Path writeZip(String name, ZipWriter writer) throws IOException {
    Path zip = tempDir.resolve(name);
    try (ZipArchiveOutputStream out = new ZipArchiveOutputStream(zip)) {
      out.setEncoding(StandardCharsets.UTF_8.name());
      writer.write(out);
    }
    return zip;
  }

  private static void addFile(ZipArchiveOutputStream out, String name, byte[] data)
      throws IOException {
    addEntry(out, name, data, 0100644);
  }

  private static void addEntry(ZipArchiveOutputStream out, String name, byte[] data, int mode)
      throws IOException {
    ZipArchiveEntry entry = new ZipArchiveEntry(name);
    if (mode != 0) entry.setUnixMode(mode);
    out.putArchiveEntry(entry);
    if (data.length > 0) out.write(data);
    out.closeArchiveEntry();
  }

  private Path newDirectory(String name) throws IOException {
    Path dir = tempDir.resolve(name + "-" + UUID.randomUUID());
    Files.createDirectories(dir);
    return dir;
  }

  private void assertFailure(Path zip, IngestionProperties limits, String code) throws IOException {
    Path destination = newDirectory("out");
    assertThatThrownBy(() -> extractor.extract(zip, destination, limits))
        .isInstanceOfSatisfying(
            IngestionException.class,
            error -> assertThat(error.code()).isEqualTo(code));
  }

  @FunctionalInterface
  private interface ZipWriter {
    void write(ZipArchiveOutputStream out) throws IOException;
  }
}
