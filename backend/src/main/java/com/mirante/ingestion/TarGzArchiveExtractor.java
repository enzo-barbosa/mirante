package com.mirante.ingestion;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.springframework.stereotype.Component;

/** Extrai tarball .tar.gz do GitHub manualmente, sem seguir links, com prefixo e limites. */
@Component
public class TarGzArchiveExtractor {

  private static final int BUFFER_SIZE = 8192;
  private static final int MAX_PATH_LENGTH = 1024;
  private static final int PREFIX_BYTES = 100;
  private static final String LFS_SIGNATURE = "version https://git-lfs.github.com/spec/v1";

  public ArchiveExtractionResult extract(
      Path tarballPath, Path destinationDirectory, IngestionProperties limits) {
    Path destination = destinationDirectory.toAbsolutePath().normalize();
    long archiveBytes;
    try {
      archiveBytes = Files.size(tarballPath);
    } catch (IOException e) {
      throw tarballInvalid();
    }
    if (archiveBytes <= 0) throw tarballInvalid();

    try (InputStream fileIn = Files.newInputStream(tarballPath);
        GzipCompressorInputStream gzip = new GzipCompressorInputStream(fileIn);
        TarArchiveInputStream tar = new TarArchiveInputStream(gzip)) {
      int entriesSeen = 0;
      int filesWritten = 0;
      long totalWritten = 0;
      String rootPrefix = null;
      List<ArchiveDiagnostic> diagnostics = new ArrayList<>();
      Set<String> seenFiles = new HashSet<>();
      TarArchiveEntry entry;
      while ((entry = tar.getNextEntry()) != null) {
        entriesSeen++;
        if (entriesSeen > limits.getMaxFiles()) {
          throw new IngestionException("FILE_LIMIT_EXCEEDED", "Limite de arquivos excedido");
        }
        boolean directory = entry.isDirectory();
        validateEntryType(entry, directory);
        String rawPath = validateRawName(entry.getName(), directory);
        String[] segments = rawPath.split("/", -1);
        if (rootPrefix == null) {
          rootPrefix = segments[0];
          if (rootPrefix.isEmpty()) throw tarballInvalid();
        } else if (!rootPrefix.equals(segments[0])) {
          throw tarballInvalid();
        }
        String safePath =
            segments.length == 1
                ? ""
                : String.join("/", Arrays.copyOfRange(segments, 1, segments.length));
        if (directory) continue;
        if (safePath.isEmpty()) throw tarballInvalid();
        if (!seenFiles.add(safePath)) throw tarballInvalid();
        if (safePath.toLowerCase(Locale.ROOT).endsWith(".zip")) {
          diagnostics.add(
              new ArchiveDiagnostic(
                  "NESTED_ARCHIVE_IGNORED",
                  "ZIP aninhado ignorado",
                  safePath,
                  Map.of("reason", "extension")));
          continue;
        }
        long declaredSize = entry.getSize();
        if (declaredSize < 0) throw tarballInvalid();
        if (declaredSize > limits.getMaxFileBytes()) {
          diagnostics.add(fileTooLarge(safePath, declaredSize, limits.getMaxFileBytes()));
          continue;
        }
        Path target = destination.resolve(safePath).normalize();
        if (!target.startsWith(destination)) {
          throw new IngestionException("UNSAFE_ARCHIVE_ENTRY", "Caminho inseguro no tarball");
        }
        try {
          byte[] prefix = readPrefix(tar, PREFIX_BYTES);
          if (isZipMagic(prefix)) {
            diagnostics.add(
                new ArchiveDiagnostic(
                    "NESTED_ARCHIVE_IGNORED",
                    "ZIP aninhado ignorado",
                    safePath,
                    Map.of("reason", "magic")));
            continue;
          }
          String prefixText = new String(prefix, StandardCharsets.UTF_8);
          if (declaredSize <= 4096 && prefixText.startsWith(LFS_SIGNATURE)) {
            diagnostics.add(
                new ArchiveDiagnostic(
                    "LFS_POINTER_IGNORED",
                    "Ponteiro Git LFS ignorado",
                    safePath,
                    Map.of()));
            continue;
          }
          Path parent = target.getParent();
          if (parent != null) Files.createDirectories(parent);
          long entryBytes = 0;
          boolean tooLarge = false;
          try (OutputStream out =
              Files.newOutputStream(
                  target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            if (prefix.length > 0) {
              if (prefix.length > limits.getMaxFileBytes()) {
                tooLarge = true;
              } else {
                checkLimits(totalWritten + prefix.length, archiveBytes, limits);
                out.write(prefix);
                entryBytes = prefix.length;
              }
            }
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while (!tooLarge && (read = tar.read(buffer)) != -1) {
              long next = entryBytes + read;
              if (next > limits.getMaxFileBytes()) {
                tooLarge = true;
                break;
              }
              checkLimits(totalWritten + next, archiveBytes, limits);
              out.write(buffer, 0, read);
              entryBytes = next;
            }
          }
          if (tooLarge) {
            Files.deleteIfExists(target);
            diagnostics.add(fileTooLarge(safePath, entryBytes, limits.getMaxFileBytes()));
            continue;
          }
          totalWritten += entryBytes;
          filesWritten++;
        } catch (IOException e) {
          throw tarballInvalid();
        } catch (IngestionException e) {
          throw e;
        }
      }
      return new ArchiveExtractionResult(
          filesWritten, totalWritten, List.copyOf(diagnostics));
    } catch (IngestionException e) {
      throw e;
    } catch (IOException e) {
      throw tarballInvalid();
    }
  }

  private static byte[] readPrefix(InputStream in, int max) throws IOException {
    byte[] buffer = new byte[max];
    int length = 0;
    while (length < max) {
      int read = in.read(buffer, length, max - length);
      if (read == -1) break;
      length += read;
    }
    return length == max ? buffer : Arrays.copyOf(buffer, length);
  }

  private static String validateRawName(String rawName, boolean directory) {
    if (rawName == null) throw unsafeEntry();
    String name = rawName;
    if (directory && name.endsWith("/")) {
      name = name.substring(0, name.length() - 1);
    }
    if (name.isEmpty() || name.length() > MAX_PATH_LENGTH) throw unsafeEntry();
    for (int i = 0; i < name.length(); i++) {
      char c = name.charAt(i);
      if (c == '\\' || c == ':' || Character.isISOControl(c)) throw unsafeEntry();
    }
    if (name.startsWith("/") || name.endsWith("/")) throw unsafeEntry();
    for (String segment : name.split("/", -1)) {
      if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) throw unsafeEntry();
    }
    return name;
  }

  private static void validateEntryType(TarArchiveEntry entry, boolean directory) {
    if (entry.isSymbolicLink()
        || entry.isLink()
        || entry.isCharacterDevice()
        || entry.isBlockDevice()
        || entry.isFIFO()
        || entry.isSparse()
        || (!directory && !entry.isFile())) {
      throw unsafeEntry();
    }
    int type = entry.getMode() & 0170000;
    if (type != 0 && type != 0100000 && type != 0040000) throw unsafeEntry();
    if (directory && type != 0 && type != 0040000) throw unsafeEntry();
    if (!directory && type != 0 && type != 0100000) throw unsafeEntry();
  }

  private static void checkLimits(
      long prospectiveTotal, long archiveBytes, IngestionProperties limits) {
    if (prospectiveTotal > limits.getMaxExtractedBytes()) {
      throw new IngestionException("EXTRACTED_SIZE_EXCEEDED", "Limite de tamanho extraído excedido");
    }
    if (prospectiveTotal > archiveBytes * (long) limits.getMaxCompressionRatio()) {
      throw new IngestionException("COMPRESSION_RATIO_EXCEEDED", "Razão de compressão excedida");
    }
  }

  private static ArchiveDiagnostic fileTooLarge(String path, long sizeBytes, long maxBytes) {
    Map<String, Object> details = new TreeMap<>();
    details.put("maxBytes", maxBytes);
    details.put("sizeBytes", sizeBytes);
    return new ArchiveDiagnostic(
        "FILE_TOO_LARGE",
        "Arquivo acima do limite individual ignorado",
        path,
        Collections.unmodifiableMap(details));
  }

  private static boolean isZipMagic(byte[] prefix) {
    if (prefix.length < 4 || prefix[0] != 'P' || prefix[1] != 'K') return false;
    return (prefix[2] == 3 && prefix[3] == 4)
        || (prefix[2] == 5 && prefix[3] == 6)
        || (prefix[2] == 7 && prefix[3] == 8);
  }

  private static IngestionException tarballInvalid() {
    return new IngestionException("TARBALL_INVALID", "Tarball inválido ou corrompido");
  }

  private static IngestionException unsafeEntry() {
    return new IngestionException("UNSAFE_ARCHIVE_ENTRY", "Entrada insegura no tarball");
  }
}
