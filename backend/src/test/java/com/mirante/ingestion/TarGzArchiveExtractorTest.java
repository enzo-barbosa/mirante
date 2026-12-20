package com.mirante.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TarGzArchiveExtractorTest {

  @TempDir Path tempDir;
  private final TarGzArchiveExtractor extractor = new TarGzArchiveExtractor();

  @Test
  void extractsSafeFilesUnderCommonPrefixIncludingLongPaxPath() throws IOException {
    String longPath =
        "repo-sha/" + ("very-long-directory-".repeat(6)) + "src/LongName.java";
    Path tar =
        writeTarGz(
            "safe.tar.gz",
            out -> {
              addDir(out, "repo-sha/");
              addFile(out, "repo-sha/pom.xml", "<project/>".getBytes(StandardCharsets.UTF_8));
              addFile(out, "repo-sha/src/App.java", "class App {}".getBytes(StandardCharsets.UTF_8));
              addFile(out, "repo-sha/empty.txt", new byte[0]);
              addFile(out, longPath, "class LongName {}".getBytes(StandardCharsets.UTF_8));
            });
    Path destination = newDirectory("safe-out");

    ArchiveExtractionResult result =
        extractor.extract(tar, destination, new IngestionProperties());

    assertThat(result.files()).isEqualTo(4);
    assertThat(result.diagnostics()).isEmpty();
    assertThat(Files.readString(destination.resolve("pom.xml"))).isEqualTo("<project/>");
    assertThat(Files.readString(destination.resolve("src/App.java"))).isEqualTo("class App {}");
    assertThat(destination.resolve("empty.txt")).isEmptyFile();
    assertThat(destination).exists();
    assertThat(result.extractedBytes())
        .isEqualTo(
            "<project/>".length() + "class App {}".length() + "class LongName {}".length());
  }

  @Test
  void rejectsUnsafePathsAndSpecialEntries() throws IOException {
    for (String unsafe :
        new String[] {
          "repo-sha/../evil.txt",
          "repo-sha/./file.txt",
          "repo-sha/a\\b.txt",
          "repo-sha/a:b.txt",
          "repo-sha//double.txt"
        }) {
      Path tar = writeTarGz("unsafe.tar.gz", out -> addFile(out, unsafe, new byte[] {1}));
      assertFailure(tar, new IngestionProperties(), "UNSAFE_ARCHIVE_ENTRY");
    }
    assertFailure(
        writeTarGz(
            "absolute.tar.gz",
            out -> addAbsoluteFile(out, "/repo-sha/abs.txt", new byte[] {1})),
        new IngestionProperties(),
        "UNSAFE_ARCHIVE_ENTRY");

    assertFailure(
        writeTarGz("symlink.tar.gz", out -> addSymlink(out, "repo-sha/link", "target")),
        new IngestionProperties(),
        "UNSAFE_ARCHIVE_ENTRY");
    assertFailure(
        writeTarGz("hardlink.tar.gz", out -> addHardlink(out, "repo-sha/hard", "repo-sha/file")),
        new IngestionProperties(),
        "UNSAFE_ARCHIVE_ENTRY");
    assertFailure(
        writeTarGz("fifo.tar.gz", out -> addSpecial(out, "repo-sha/fifo", TarConstants.LF_FIFO)),
        new IngestionProperties(),
        "UNSAFE_ARCHIVE_ENTRY");
  }

  @Test
  void rejectsInvalidStructurePrefixAndCorruptTarball() throws IOException {
    Path outsidePrefix =
        writeTarGz(
            "outside.tar.gz",
            out -> {
              addFile(out, "repo-sha/a.txt", new byte[] {1});
              addFile(out, "other/b.txt", new byte[] {1});
            });
    assertFailure(outsidePrefix, new IngestionProperties(), "TARBALL_INVALID");

    Path fileRoot = writeTarGz("file-root.tar.gz", out -> addFile(out, "repo-sha", new byte[] {1}));
    assertFailure(fileRoot, new IngestionProperties(), "TARBALL_INVALID");

    Path corrupt = tempDir.resolve("corrupt.tar.gz");
    Files.write(corrupt, new byte[] {1, 2, 3, 4});
    assertFailure(corrupt, new IngestionProperties(), "TARBALL_INVALID");

    Path empty = tempDir.resolve("empty.tar.gz");
    Files.write(empty, new byte[0]);
    assertFailure(empty, new IngestionProperties(), "TARBALL_INVALID");
  }

  @Test
  void enforcesCountSizeAndRatioLimits() throws IOException {
    IngestionProperties maxFiles = new IngestionProperties();
    maxFiles.setMaxFiles(2);
    Path threeEntries =
        writeTarGz(
            "three.tar.gz",
            out -> {
              addFile(out, "repo-sha/a.txt", new byte[] {1});
              addFile(out, "repo-sha/b.txt", new byte[] {1});
              addFile(out, "repo-sha/c.txt", new byte[] {1});
            });
    assertFailure(threeEntries, maxFiles, "FILE_LIMIT_EXCEEDED");

    IngestionProperties smallTotal = new IngestionProperties();
    smallTotal.setMaxExtractedBytes(10);
    smallTotal.setMaxFileBytes(100);
    smallTotal.setMaxCompressionRatio(100000);
    Path twentyBytes =
        writeTarGz("twenty.tar.gz", out -> addFile(out, "repo-sha/a.txt", new byte[20]));
    assertFailure(twentyBytes, smallTotal, "EXTRACTED_SIZE_EXCEEDED");

    IngestionProperties ratio = new IngestionProperties();
    ratio.setMaxFileBytes(1_000_000);
    ratio.setMaxExtractedBytes(1_000_000);
    ratio.setMaxCompressionRatio(5);
    Path bomb =
        writeTarGz("bomb.tar.gz", out -> addFile(out, "repo-sha/zeros.txt", new byte[10_000]));
    assertFailure(bomb, ratio, "COMPRESSION_RATIO_EXCEEDED");
  }

  @Test
  void ignoresLargeNestedZipAndLfsPointerWithDiagnostics() throws IOException {
    IngestionProperties limits = new IngestionProperties();
    limits.setMaxFileBytes(80);
    limits.setMaxExtractedBytes(1000);
    limits.setMaxCompressionRatio(100000);
    byte[] lfs =
        "version https://git-lfs.github.com/spec/v1\noid sha256:abc\nsize 123\n"
            .getBytes(StandardCharsets.UTF_8);
    Path tar =
        writeTarGz(
            "diagnostics.tar.gz",
            out -> {
              addDir(out, "repo-sha/");
              addFile(out, "repo-sha/small.txt", "ok".getBytes(StandardCharsets.UTF_8));
              addFile(out, "repo-sha/empty.txt", new byte[0]);
              addFile(out, "repo-sha/big.txt", "1234567890".repeat(9).getBytes(StandardCharsets.UTF_8));
              addFile(out, "repo-sha/inner.zip", "not-important".getBytes(StandardCharsets.UTF_8));
              addFile(out, "repo-sha/renamed.bin", new byte[] {'P', 'K', 3, 4, 0, 0});
              addFile(out, "repo-sha/lfs.bin", lfs);
            });
    Path destination = newDirectory("diagnostics-out");

    ArchiveExtractionResult result = extractor.extract(tar, destination, limits);

    assertThat(result.files()).isEqualTo(2);
    assertThat(result.diagnostics())
        .extracting(ArchiveDiagnostic::code)
        .containsExactly(
            "FILE_TOO_LARGE",
            "NESTED_ARCHIVE_IGNORED",
            "NESTED_ARCHIVE_IGNORED",
            "LFS_POINTER_IGNORED");
    assertThat(destination.resolve("small.txt")).hasContent("ok");
    assertThat(destination.resolve("empty.txt")).isEmptyFile();
    assertThat(destination.resolve("big.txt")).doesNotExist();
    assertThat(destination.resolve("inner.zip")).doesNotExist();
    assertThat(destination.resolve("renamed.bin")).doesNotExist();
    assertThat(destination.resolve("lfs.bin")).doesNotExist();
  }

  private Path writeTarGz(String name, TarWriter writer) throws IOException {
    Path path = tempDir.resolve(name);
    try (OutputStream file = Files.newOutputStream(path);
        GzipCompressorOutputStream gzip = new GzipCompressorOutputStream(file);
        TarArchiveOutputStream tar = new TarArchiveOutputStream(gzip)) {
      tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
      writer.write(tar);
    }
    return path;
  }

  private static void addDir(TarArchiveOutputStream tar, String name) throws IOException {
    TarArchiveEntry entry = new TarArchiveEntry(name, TarConstants.LF_DIR);
    entry.setMode(0040755);
    entry.setSize(0);
    tar.putArchiveEntry(entry);
    tar.closeArchiveEntry();
  }

  private static void addAbsoluteFile(TarArchiveOutputStream tar, String name, byte[] data)
      throws IOException {
    TarArchiveEntry entry = new TarArchiveEntry(name, true);
    entry.setMode(0100644);
    entry.setSize(data.length);
    tar.putArchiveEntry(entry);
    if (data.length > 0) tar.write(data);
    tar.closeArchiveEntry();
  }

  private static void addFile(TarArchiveOutputStream tar, String name, byte[] data)
      throws IOException {
    TarArchiveEntry entry = new TarArchiveEntry(name);
    entry.setMode(0100644);
    entry.setSize(data.length);
    tar.putArchiveEntry(entry);
    if (data.length > 0) tar.write(data);
    tar.closeArchiveEntry();
  }

  private static void addSymlink(TarArchiveOutputStream tar, String name, String link)
      throws IOException {
    TarArchiveEntry entry = new TarArchiveEntry(name, TarConstants.LF_SYMLINK);
    entry.setLinkName(link);
    entry.setMode(0120777);
    entry.setSize(0);
    tar.putArchiveEntry(entry);
    tar.closeArchiveEntry();
  }

  private static void addHardlink(TarArchiveOutputStream tar, String name, String link)
      throws IOException {
    TarArchiveEntry entry = new TarArchiveEntry(name, TarConstants.LF_LINK);
    entry.setLinkName(link);
    entry.setMode(0100644);
    entry.setSize(0);
    tar.putArchiveEntry(entry);
    tar.closeArchiveEntry();
  }

  private static void addSpecial(TarArchiveOutputStream tar, String name, byte flag)
      throws IOException {
    TarArchiveEntry entry = new TarArchiveEntry(name, flag);
    entry.setMode(0010644);
    entry.setSize(0);
    tar.putArchiveEntry(entry);
    tar.closeArchiveEntry();
  }

  private Path newDirectory(String name) throws IOException {
    Path dir = tempDir.resolve(name + "-" + UUID.randomUUID());
    Files.createDirectories(dir);
    return dir;
  }

  private void assertFailure(Path tar, IngestionProperties limits, String code) throws IOException {
    Path destination = newDirectory("out");
    assertThatThrownBy(() -> extractor.extract(tar, destination, limits))
        .isInstanceOfSatisfying(
            IngestionException.class,
            error -> assertThat(error.code()).isEqualTo(code));
  }

  @FunctionalInterface
  private interface TarWriter {
    void write(TarArchiveOutputStream out) throws IOException;
  }
}
