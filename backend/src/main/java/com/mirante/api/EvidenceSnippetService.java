package com.mirante.api;

import com.mirante.persistence.ArtifactStorage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Lê trecho de fonte do snapshot com validação canônica de caminho, tamanho e limites. */
@Service
public class EvidenceSnippetService {

  static final long MAX_SOURCE_BYTES = 1024L * 1024L;
  static final int MAX_SNIPPET_TEXT_BYTES = 64 * 1024;

  private final ApiQueryRepository queries;
  private final ArtifactStorage storage;

  public EvidenceSnippetService(ApiQueryRepository queries, ArtifactStorage storage) {
    this.queries = queries;
    this.storage = storage;
  }

  public ApiDtos.Snippet snippet(
      UUID runId, String evidenceId, int contextLines, int maxLines) {
    ApiQueryRepository.EvidenceRow evidence =
        queries
            .evidence(runId, evidenceId)
            .orElseThrow(
                () ->
                    new ApiException(
                        HttpStatus.NOT_FOUND, "EVIDENCE_NOT_FOUND", "Evidência não encontrada"));
    String snapshotRoot =
        queries
            .snapshotRoot(runId)
            .orElseThrow(EvidenceSnippetService::sourceNotFound);
    Path file = resolveSourceFile(snapshotRoot, evidence.path());
    byte[] bytes = readLimited(file);
    String text = decodeUtf8Strict(bytes);
    List<String> lines = text.lines().toList();
    if (evidence.startLine() < 1
        || evidence.endLine() < evidence.startLine()
        || evidence.endLine() > lines.size()) {
      throw sourceNotFound();
    }

    int from = Math.max(1, evidence.startLine() - contextLines);
    int to = Math.min(lines.size(), evidence.endLine() + contextLines);
    boolean truncated = false;
    if ((long) to - from + 1 > maxLines) {
      from = evidence.startLine();
      to = (int) Math.min(lines.size(), (long) from + maxLines - 1);
      truncated = true;
    }

    List<ApiDtos.SnippetLine> result = new ArrayList<>();
    int usedBytes = 0;
    int toLine = from;
    for (int lineNumber = from; lineNumber <= to; lineNumber++) {
      String line = lines.get(lineNumber - 1);
      int lineBytes = line.getBytes(StandardCharsets.UTF_8).length;
      if (usedBytes + lineBytes <= MAX_SNIPPET_TEXT_BYTES) {
        result.add(new ApiDtos.SnippetLine(lineNumber, line));
        usedBytes += lineBytes;
        toLine = lineNumber;
      } else {
        int remaining = MAX_SNIPPET_TEXT_BYTES - usedBytes;
        if (remaining > 0) {
          String prefix = utf8Prefix(line, remaining);
          result.add(new ApiDtos.SnippetLine(lineNumber, prefix));
          toLine = lineNumber;
        }
        truncated = true;
        break;
      }
    }

    return new ApiDtos.Snippet(
        evidence.id(),
        evidence.path(),
        evidence.startLine(),
        evidence.startCol(),
        evidence.endLine(),
        evidence.endCol(),
        contextLines,
        maxLines,
        from,
        toLine,
        truncated,
        List.copyOf(result));
  }

  private Path resolveSourceFile(String snapshotRoot, String evidencePath) {
    try {
      Path root = storage.root();
      Path rootReal = root.toRealPath();
      Path snapshotCandidate = root.resolve(validateRelative(snapshotRoot)).normalize();
      if (!snapshotCandidate.startsWith(root)) throw sourceNotFound();
      Path snapshotReal = snapshotCandidate.toRealPath();
      if (!snapshotReal.startsWith(rootReal) || !Files.isDirectory(snapshotReal)) {
        throw sourceNotFound();
      }
      Path fileCandidate = snapshotCandidate.resolve(validateRelative(evidencePath)).normalize();
      if (!fileCandidate.startsWith(snapshotCandidate)) throw sourceNotFound();
      Path fileReal = fileCandidate.toRealPath();
      if (!fileReal.startsWith(snapshotReal) || !Files.isRegularFile(fileReal)) {
        throw sourceNotFound();
      }
      return fileReal;
    } catch (ApiException e) {
      throw e;
    } catch (IOException | InvalidPathException | SecurityException e) {
      throw sourceNotFound();
    }
  }

  private byte[] readLimited(Path file) {
    try {
      if (Files.size(file) > MAX_SOURCE_BYTES) throw sourceNotFound();
      byte[] bytes;
      try (InputStream in = Files.newInputStream(file)) {
        bytes = in.readNBytes((int) MAX_SOURCE_BYTES + 1);
      }
      if (bytes.length > MAX_SOURCE_BYTES) throw sourceNotFound();
      return bytes;
    } catch (ApiException e) {
      throw e;
    } catch (IOException | SecurityException e) {
      throw sourceNotFound();
    }
  }

  private static String decodeUtf8Strict(byte[] bytes) {
    CharsetDecoder decoder =
        StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
    try {
      return decoder.decode(ByteBuffer.wrap(bytes)).toString();
    } catch (CharacterCodingException e) {
      throw sourceNotFound();
    }
  }

  private static Path validateRelative(String value) {
    if (value == null || value.isBlank() || value.startsWith("/") || value.contains("\\")) {
      throw sourceNotFound();
    }
    for (String segment : value.split("/")) {
      if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
        throw sourceNotFound();
      }
    }
    return Path.of(value);
  }

  private static String utf8Prefix(String value, int maxBytes) {
    int bytes = 0;
    int index = 0;
    while (index < value.length()) {
      int codePoint = value.codePointAt(index);
      int size = utf8Length(codePoint);
      if (bytes + size > maxBytes) break;
      bytes += size;
      index += Character.charCount(codePoint);
    }
    return value.substring(0, index);
  }

  private static int utf8Length(int codePoint) {
    if (codePoint <= 0x7F) return 1;
    if (codePoint <= 0x7FF) return 2;
    if (codePoint <= 0xFFFF) return 3;
    return 4;
  }

  private static ApiException sourceNotFound() {
    return new ApiException(
        HttpStatus.NOT_FOUND, "EVIDENCE_SOURCE_NOT_FOUND", "Fonte da evidência indisponível");
  }
}
