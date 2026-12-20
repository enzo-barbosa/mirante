package com.mirante.persistence;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/** Volume local: snapshots/<id>/, runs/<id>/facts/*.json e tmp/worker/<runId>/ (temp), com caminho seguro. */
@Service
public class ArtifactStorage {

  public static final long MAX_ARTIFACT_BYTES = 64L * 1024 * 1024;
  private static final Pattern SAFE_SEGMENT = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._+-]{0,63}$");

  public record StoredArtifact(
      String kind,
      String producerId,
      String producerVersion,
      String schemaVersion,
      String relPath,
      String sha256,
      long sizeBytes) {}

  private final StorageProperties properties;

  public ArtifactStorage(StorageProperties properties) {
    this.properties = properties;
  }

  public Path root() {
    return properties.getRoot().toAbsolutePath().normalize();
  }

  public Path snapshotDirectory(UUID snapshotId) {
    if (snapshotId == null) throw new StorageException("ARTIFACT_INVALID", "snapshotId ausente");
    return root().resolve("snapshots").resolve(snapshotId.toString());
  }

  public StoredArtifact storeFacts(
      UUID runId, String producerId, String producerVersion, String schemaVersion, String factsJson) {
    if (runId == null) throw new StorageException("ARTIFACT_INVALID", "runId ausente");
    if (!safeSegment(producerId) || !safeSegment(producerVersion) || !safeSegment(schemaVersion)) {
      throw new StorageException("ARTIFACT_INVALID", "produtor/versão/schema inválidos");
    }
    if (factsJson == null) throw new StorageException("ARTIFACT_INVALID", "conteúdo ausente");
    byte[] bytes = factsJson.getBytes(StandardCharsets.UTF_8);
    if (bytes.length > MAX_ARTIFACT_BYTES) {
      throw new StorageException("ARTIFACT_TOO_LARGE", "artefato facts acima do limite");
    }
    String relative = "runs/" + runId + "/facts/" + producerId + "-" + producerVersion + ".json";
    Path target = safeResolve(relative);
    if (Files.exists(target)) {
      throw new StorageException("ARTIFACT_EXISTS", "artefato já existe para o run");
    }
    try {
      Files.createDirectories(target.getParent());
      Path temp = Files.createTempFile(target.getParent(), "." + target.getFileName(), ".tmp");
      try {
        Files.write(temp, bytes);
        try {
          Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
          Files.move(temp, target);
        }
      } catch (IOException | RuntimeException e) {
        Files.deleteIfExists(temp);
        throw e;
      }
    } catch (IOException e) {
      throw new StorageException("ARTIFACT_WRITE_FAILED", "falha ao gravar artefato", e);
    }
    return new StoredArtifact(
        "facts",
        producerId,
        producerVersion,
        schemaVersion,
        relative,
        sha256Hex(bytes),
        bytes.length);
  }

  public byte[] readArtifact(String relPath) {
    Path path = safeResolve(relPath);
    try {
      return Files.readAllBytes(path);
    } catch (IOException e) {
      throw new StorageException("ARTIFACT_READ_FAILED", "falha ao ler artefato", e);
    }
  }

  public void deleteArtifact(String relPath) {
    try {
      Files.deleteIfExists(safeResolve(relPath));
    } catch (IOException e) {
      throw new StorageException("ARTIFACT_DELETE_FAILED", "falha ao remover artefato", e);
    }
  }

  /** Remove runs/<id> de um projeto excluído ou de um run interrompido, sem seguir symlinks. */
  public void deleteRunDirectory(UUID runId) {
    if (runId == null) throw new StorageException("ARTIFACT_INVALID", "runId ausente");
    deleteTree(root().resolve("runs").resolve(runId.toString()));
  }

  /** Remove snapshots/<id> e runs/<id> de um projeto excluído, sem seguir symlinks. */
  public void deleteDataDirectories(Collection<UUID> snapshotIds, Collection<UUID> runIds) {
    for (UUID snapshotId : snapshotIds) {
      deleteTree(snapshotDirectory(snapshotId));
      deleteIngestionStaging(snapshotId);
    }
    for (UUID runId : runIds) {
      deleteRunDirectory(runId);
      deleteTree(workerTempDirectory(runId));
    }
  }

  public Path ingestionStagingDirectory() {
    return root().resolve("tmp").resolve("ingest");
  }

  public Path zipStagingFile(UUID snapshotId) {
    return ingestionStagingFile(snapshotId, ".zip");
  }

  public Path githubTarballStagingFile(UUID snapshotId) {
    return ingestionStagingFile(snapshotId, ".tar.gz");
  }

  public Path extractionStagingDirectory(UUID snapshotId) {
    return ingestionStagingFile(snapshotId, ".extract");
  }

  public Path workerTempDirectory(UUID runId) {
    if (runId == null) {
      throw new StorageException("ARTIFACT_INVALID", "runId ausente");
    }
    return root().resolve("tmp").resolve("worker").resolve(runId.toString());
  }

  public void deleteIngestionStaging(UUID snapshotId) {
    deleteTree(zipStagingFile(snapshotId));
    deleteTree(githubTarballStagingFile(snapshotId));
    deleteTree(extractionStagingDirectory(snapshotId));
  }

  public void deleteSnapshotDirectory(UUID snapshotId) {
    deleteTree(snapshotDirectory(snapshotId));
  }

  /** Move a extração temporária para snapshots/<id> de forma atômica (fallback move). */
  public void promoteExtraction(UUID snapshotId, Path stagingDirectory) {
    if (stagingDirectory == null) {
      throw new StorageException("ARTIFACT_INVALID", "staging de extração ausente");
    }
    Path staged = extractionStagingDirectory(snapshotId);
    if (!staged.equals(stagingDirectory.toAbsolutePath().normalize())) {
      throw new StorageException("ARTIFACT_INVALID", "staging de extração inválido");
    }
    Path target = snapshotDirectory(snapshotId);
    if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
      throw new StorageException("ARTIFACT_EXISTS", "snapshot já existe no volume");
    }
    try {
      Files.createDirectories(target.getParent());
      try {
        Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(staged, target);
      }
    } catch (IOException e) {
      throw new StorageException("ARTIFACT_WRITE_FAILED", "falha ao promover snapshot", e);
    }
  }

  private Path ingestionStagingFile(UUID snapshotId, String suffix) {
    if (snapshotId == null) {
      throw new StorageException("ARTIFACT_INVALID", "snapshotId ausente");
    }
    return ingestionStagingDirectory().resolve(snapshotId + suffix);
  }

  /** Remove uma árvore dentro do volume sem seguir symlinks. */
  public void deleteTree(Path target) {
    if (target == null) {
      throw new StorageException("ARTIFACT_INVALID", "diretório ausente");
    }
    Path normalized = target.toAbsolutePath().normalize();
    if (!normalized.startsWith(root()) || normalized.equals(root())) {
      throw new StorageException("ARTIFACT_INVALID", "diretório fora do volume");
    }
    if (!Files.exists(normalized, LinkOption.NOFOLLOW_LINKS)) return;
    try (Stream<Path> paths = Files.walk(normalized)) {
      paths
          .sorted(Comparator.reverseOrder())
          .forEach(
              path -> {
                try {
                  Files.deleteIfExists(path);
                } catch (IOException e) {
                  throw new UncheckedIOException(e);
                }
              });
    } catch (IOException | UncheckedIOException e) {
      throw new StorageException(
          "ARTIFACT_DELETE_FAILED", "falha ao remover diretório do volume", e);
    }
  }

  Path safeResolve(String relPath) {
    if (relPath == null || relPath.isBlank() || relPath.startsWith("/") || relPath.contains("\\")) {
      throw new StorageException("ARTIFACT_INVALID", "caminho relativo inválido");
    }
    for (String segment : relPath.split("/")) {
      if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
        throw new StorageException("ARTIFACT_INVALID", "caminho relativo inválido");
      }
    }
    Path resolved = root().resolve(relPath).normalize();
    if (!resolved.startsWith(root())) {
      throw new StorageException("ARTIFACT_INVALID", "caminho fora do volume");
    }
    return resolved;
  }

  private static boolean safeSegment(String value) {
    return value != null && SAFE_SEGMENT.matcher(value).matches();
  }

  private static String sha256Hex(byte[] bytes) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 indisponível", e);
    }
  }
}
