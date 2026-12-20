package com.mirante.ingestion;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.springframework.stereotype.Component;

/** Extrai ZIP manualmente para diretório temporário, com validação de caminho/tipo e limites. */
@Component
public class ZipArchiveExtractor {

  private static final int BUFFER_SIZE = 8192;
  private static final int MAX_PATH_LENGTH = 1024;

  public record Diagnostic(
      String code, String message, String path, Map<String, Object> details) {}

  public record ExtractionResult(
      int files, long extractedBytes, List<Diagnostic> diagnostics) {}

  public ExtractionResult extract(
      Path zipPath, Path destinationDirectory, IngestionProperties limits) {
    Path destination = destinationDirectory.toAbsolutePath().normalize();
    try (ZipFile zip = new ZipFile(zipPath, StandardCharsets.UTF_8.name())) {
      long archiveBytes;
      try {
        archiveBytes = Files.size(zipPath);
      } catch (IOException e) {
        throw new IngestionException("INGESTION_FAILED", "Falha ao ler staging do ZIP");
      }
      if (archiveBytes <= 0) throw invalidZip();

      int entriesSeen = 0;
      int filesWritten = 0;
      long totalWritten = 0;
      List<Diagnostic> diagnostics = new ArrayList<>();
      Set<String> seenFiles = new HashSet<>();
      Enumeration<ZipArchiveEntry> entries = zip.getEntries();
      while (entries.hasMoreElements()) {
        ZipArchiveEntry entry = entries.nextElement();
        entriesSeen++;
        if (entriesSeen > limits.getMaxFiles()) {
          throw new IngestionException("FILE_LIMIT_EXCEEDED", "Limite de arquivos excedido");
        }
        boolean directory = entry.isDirectory();
        String safePath = validateEntryName(entry.getName(), directory);
        validateEntryType(entry, directory);
        if (directory) continue;
        if (!seenFiles.add(safePath)) {
          throw invalidZip();
        }
        if (safePath.toLowerCase(Locale.ROOT).endsWith(".zip")) {
          diagnostics.add(
              new Diagnostic(
                  "NESTED_ARCHIVE_IGNORED",
                  "ZIP aninhado ignorado",
                  safePath,
                  Map.of("reason", "extension")));
          continue;
        }
        long declaredSize = entry.getSize();
        long compressedSize = entry.getCompressedSize();
        if (declaredSize < 0 || compressedSize < 0) throw invalidZip();
        if (declaredSize > limits.getMaxFileBytes()) {
          diagnostics.add(fileTooLarge(safePath, declaredSize, limits.getMaxFileBytes()));
          continue;
        }
        if (!zip.canReadEntryData(entry)) throw invalidZip();
        Path target = destination.resolve(safePath).normalize();
        if (!target.startsWith(destination)) {
          throw new IngestionException("UNSAFE_ARCHIVE_ENTRY", "Caminho inseguro no ZIP");
        }
        try (InputStream in = zip.getInputStream(entry)) {
          byte[] prefix = in.readNBytes(4);
          if (isZipMagic(prefix)) {
            diagnostics.add(
                new Diagnostic(
                    "NESTED_ARCHIVE_IGNORED",
                    "ZIP aninhado ignorado",
                    safePath,
                    Map.of("reason", "magic")));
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
                checkLimits(
                    totalWritten + prefix.length,
                    prefix.length,
                    compressedSize,
                    archiveBytes,
                    limits);
                out.write(prefix);
                entryBytes = prefix.length;
              }
            }
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while (!tooLarge && (read = in.read(buffer)) != -1) {
              long nextEntryBytes = entryBytes + read;
              if (nextEntryBytes > limits.getMaxFileBytes()) {
                tooLarge = true;
                break;
              }
              checkLimits(
                  totalWritten + nextEntryBytes,
                  nextEntryBytes,
                  compressedSize,
                  archiveBytes,
                  limits);
              out.write(buffer, 0, read);
              entryBytes = nextEntryBytes;
            }
          } catch (IOException e) {
            throw invalidZip();
          }
          if (tooLarge) {
            try {
              Files.deleteIfExists(target);
            } catch (IOException e) {
              throw new IngestionException("INGESTION_FAILED", "Falha ao limpar entrada ignorada");
            }
            diagnostics.add(fileTooLarge(safePath, entryBytes, limits.getMaxFileBytes()));
            continue;
          }
          if (entryBytes > 0 && compressedSize == 0) throw ratioExceeded();
          totalWritten += entryBytes;
          filesWritten++;
        } catch (IOException e) {
          throw invalidZip();
        } catch (IngestionException e) {
          throw e;
        }
      }
      return new ExtractionResult(filesWritten, totalWritten, List.copyOf(diagnostics));
    } catch (IngestionException e) {
      throw e;
    } catch (IOException e) {
      throw invalidZip();
    }
  }

  private static String validateEntryName(String rawName, boolean directory) {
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

  private static void validateEntryType(ZipArchiveEntry entry, boolean directory) {
    if (entry.isUnixSymlink()) throw unsafeEntry();
    int type = entry.getUnixMode() & 0170000;
    if (directory) {
      if (type != 0 && type != 0040000) throw unsafeEntry();
    } else if (type != 0 && type != 0100000) {
      throw unsafeEntry();
    }
  }

  private static void checkLimits(
      long prospectiveTotal,
      long entryBytes,
      long compressedSize,
      long archiveBytes,
      IngestionProperties limits) {
    if (prospectiveTotal > limits.getMaxExtractedBytes()) {
      throw new IngestionException("EXTRACTED_SIZE_EXCEEDED", "Limite de tamanho extraído excedido");
    }
    long ratio = limits.getMaxCompressionRatio();
    if (prospectiveTotal > archiveBytes * ratio) throw ratioExceeded();
    if (compressedSize > 0 && entryBytes > compressedSize * ratio) throw ratioExceeded();
  }

  private static Diagnostic fileTooLarge(String path, long sizeBytes, long maxBytes) {
    Map<String, Object> details = new TreeMap<>();
    details.put("maxBytes", maxBytes);
    details.put("sizeBytes", sizeBytes);
    return new Diagnostic(
        "FILE_TOO_LARGE",
        "Arquivo acima do limite individual ignorado",
        path,
        java.util.Collections.unmodifiableMap(details));
  }

  private static boolean isZipMagic(byte[] prefix) {
    if (prefix.length < 4 || prefix[0] != 'P' || prefix[1] != 'K') return false;
    return (prefix[2] == 3 && prefix[3] == 4)
        || (prefix[2] == 5 && prefix[3] == 6)
        || (prefix[2] == 7 && prefix[3] == 8);
  }

  private static IngestionException invalidZip() {
    return new IngestionException("ZIP_INVALID", "ZIP inválido ou corrompido");
  }

  private static IngestionException unsafeEntry() {
    return new IngestionException("UNSAFE_ARCHIVE_ENTRY", "Entrada insegura no ZIP");
  }

  private static IngestionException ratioExceeded() {
    return new IngestionException("COMPRESSION_RATIO_EXCEEDED", "Razão de compressão excedida");
  }
}
