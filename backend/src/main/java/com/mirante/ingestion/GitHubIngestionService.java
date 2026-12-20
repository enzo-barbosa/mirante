package com.mirante.ingestion;

import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.entity.Snapshot;
import com.mirante.persistence.repository.SnapshotRepository;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Ingere snapshot GitHub público: resolve commit, baixa tarball com allowlist e extrai seguro. */
@Service
public class GitHubIngestionService {

  private static final Logger log = LoggerFactory.getLogger(GitHubIngestionService.class);

  private static final Set<String> ALLOWED_HOSTS =
      Set.of("github.com", "api.github.com", "codeload.github.com");
  private static final Pattern COMMIT_SHA = Pattern.compile("^[0-9a-f]{40}$");
  private static final int MAX_METADATA_BYTES = 1024 * 1024;
  private static final int BUFFER_SIZE = 8192;

  private final SnapshotRepository snapshots;
  private final JdbcClient jdbc;
  private final ObjectMapper objectMapper;
  private final TransactionTemplate transactions;
  private final ArtifactStorage storage;
  private final IngestionProperties properties;
  private final GitHubProperties githubProperties;
  private final GitHubTransport transport;
  private final TarGzArchiveExtractor extractor;
  private final IngestionDiagnosticWriter diagnosticWriter;

  public GitHubIngestionService(
      SnapshotRepository snapshots,
      JdbcClient jdbc,
      ObjectMapper objectMapper,
      PlatformTransactionManager transactionManager,
      ArtifactStorage storage,
      IngestionProperties properties,
      GitHubProperties githubProperties,
      GitHubTransport transport,
      TarGzArchiveExtractor extractor,
      IngestionDiagnosticWriter diagnosticWriter) {
    this.snapshots = snapshots;
    this.jdbc = jdbc;
    this.objectMapper = objectMapper;
    this.transactions = new TransactionTemplate(transactionManager);
    this.storage = storage;
    this.properties = properties;
    this.githubProperties = githubProperties;
    this.transport = transport;
    this.extractor = extractor;
    this.diagnosticWriter = diagnosticWriter;
  }

  public ArchiveExtractionResult ingest(UUID snapshotId, UUID runId) {
    if (snapshotId == null || runId == null) {
      throw new IngestionException("INGESTION_FAILED", "Snapshot ou run ausente");
    }
    Snapshot snapshot =
        snapshots
            .findById(snapshotId)
            .orElseThrow(
                () -> new IngestionException("INGESTION_FAILED", "Snapshot ausente"));
    if (!"pending".equals(snapshot.status)) {
      throw new IngestionException("INGESTION_FAILED", "Snapshot não está pending");
    }
    if (!"github".equals(snapshot.sourceType)) {
      throw new IngestionException("INGESTION_FAILED", "Snapshot não é GitHub");
    }
    Long runCount =
        jdbc.sql(
                "SELECT count(*) FROM analysis_run WHERE id = :runId AND snapshot_id = :snapshotId")
            .param("runId", runId)
            .param("snapshotId", snapshotId)
            .query(Long.class)
            .single();
    if (runCount == null || runCount == 0) {
      throw new IngestionException("INGESTION_FAILED", "Run inválido para o snapshot");
    }
    GitHubRepositoryUrl repoUrl;
    try {
      repoUrl = GitHubRepositoryUrl.parse(snapshot.sourceRef);
    } catch (IllegalArgumentException e) {
      markFailedQuietly(snapshotId, "INVALID_GITHUB_URL");
      cleanupFailureQuietly(snapshotId);
      throw new IngestionException("INVALID_GITHUB_URL", "URL do GitHub inválida");
    }

    Path tarball = storage.githubTarballStagingFile(snapshotId);
    Path staging = storage.extractionStagingDirectory(snapshotId);
    try {
      cleanupStagingQuietly(snapshotId);
      String commitSha = resolveCommitSha(repoUrl);
      TarballDownload download = downloadTarball(repoUrl, commitSha, snapshotId, tarball);
      if (Files.exists(staging, LinkOption.NOFOLLOW_LINKS)) storage.deleteTree(staging);
      Files.createDirectories(staging);
      ArchiveExtractionResult result = extractor.extract(tarball, staging, properties);
      storage.promoteExtraction(snapshotId, staging);
      try {
        transactions.executeWithoutResult(
            status -> {
              Snapshot current =
                  snapshots
                      .findById(snapshotId)
                      .orElseThrow(
                          () ->
                              new IngestionException(
                                  "INGESTION_FAILED", "Snapshot ausente"));
              current.status = "ready";
              current.contentHash = download.sha256();
              current.sourceRef = repoUrl.commitUrl(commitSha);
              current.contentRef = repoUrl.tarballUri(commitSha).toString();
              current.updatedAt = Instant.now();
              snapshots.save(current);
              diagnosticWriter.write(runId, result.diagnostics());
            });
      } catch (RuntimeException e) {
        deleteSnapshotQuietly(snapshotId);
        throw e;
      }
      cleanupStagingQuietly(snapshotId);
      return result;
    } catch (IngestionException e) {
      markFailedQuietly(snapshotId, e.code());
      cleanupFailureQuietly(snapshotId);
      throw e;
    } catch (IOException | RuntimeException e) {
      markFailedQuietly(snapshotId, "INGESTION_FAILED");
      cleanupFailureQuietly(snapshotId);
      throw new IngestionException("INGESTION_FAILED", "Falha na ingestão");
    }
  }

  private String resolveCommitSha(GitHubRepositoryUrl repoUrl) {
    try (GitHubResponse response = getWithRedirects(repoUrl.commitsApiUri(), "application/vnd.github+json")) {
      int status = response.status();
      if (status == 404 || status == 409 || status == 401) {
        throw new IngestionException(
            "REPOSITORY_NOT_FOUND", "Repositório não encontrado ou não suportado");
      }
      if (status == 403) {
        if (!"0".equals(response.header("X-RateLimit-Remaining"))) {
          throw new IngestionException(
              "REPOSITORY_NOT_FOUND", "Repositório não encontrado ou não suportado");
        }
        throw new IngestionException("GITHUB_REQUEST_FAILED", "Falha na requisição ao GitHub");
      }
      if (status != 200) {
        throw new IngestionException("GITHUB_REQUEST_FAILED", "Falha na requisição ao GitHub");
      }
      byte[] body = readCapped(response.body(), MAX_METADATA_BYTES);
      JsonNode root;
      try {
        root = objectMapper.readTree(new String(body, StandardCharsets.UTF_8));
      } catch (RuntimeException e) {
        throw new IngestionException("GITHUB_REQUEST_FAILED", "Falha na requisição ao GitHub");
      }
      if (root == null || !root.isArray()) {
        throw new IngestionException("GITHUB_REQUEST_FAILED", "Falha na requisição ao GitHub");
      }
      if (root.size() == 0) {
        throw new IngestionException(
            "REPOSITORY_NOT_FOUND", "Repositório não encontrado ou não suportado");
      }
      JsonNode shaNode = root.get(0).get("sha");
      if (shaNode == null || !shaNode.isString()) {
        throw new IngestionException("GITHUB_REQUEST_FAILED", "Falha na requisição ao GitHub");
      }
      String sha = shaNode.asString();
      if (!COMMIT_SHA.matcher(sha).matches()) {
        throw new IngestionException("GITHUB_REQUEST_FAILED", "Falha na requisição ao GitHub");
      }
      return sha;
    }
  }

  private TarballDownload downloadTarball(
      GitHubRepositoryUrl repoUrl, String commitSha, UUID snapshotId, Path target) {
    Path stagingDirectory = storage.ingestionStagingDirectory();
    try {
      Files.createDirectories(stagingDirectory);
    } catch (IOException e) {
      throw new IngestionException("INGESTION_FAILED", "Falha na ingestão");
    }
    try (GitHubResponse response = getWithRedirects(repoUrl.tarballUri(commitSha), "application/octet-stream")) {
      int status = response.status();
      if (status == 404) {
        throw new IngestionException(
            "REPOSITORY_NOT_FOUND", "Repositório não encontrado ou não suportado");
      }
      if (status != 200) {
        throw new IngestionException("GITHUB_REQUEST_FAILED", "Falha na requisição ao GitHub");
      }
      String sha256 = saveTarball(response.body(), snapshotId, stagingDirectory, target);
      return new TarballDownload(sha256);
    }
  }

  private String saveTarball(
      InputStream body, UUID snapshotId, Path stagingDirectory, Path target) {
    Path temp = null;
    try {
      temp = Files.createTempFile(stagingDirectory, "." + snapshotId, ".download");
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      long total = 0;
      try (OutputStream out =
          Files.newOutputStream(
              temp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
        if (body == null) {
          throw new IngestionException("GITHUB_REQUEST_FAILED", "Falha na requisição ao GitHub");
        }
        try {
          byte[] buffer = new byte[BUFFER_SIZE];
          int read;
          while ((read = body.read(buffer)) != -1) {
            total += read;
            if (total > properties.getMaxTarballBytes()) {
              throw new IngestionException("TARBALL_TOO_LARGE", "Tarball acima do limite");
            }
            digest.update(buffer, 0, read);
            out.write(buffer, 0, read);
          }
        } catch (IOException e) {
          throw new IngestionException("GITHUB_REQUEST_FAILED", "Falha na requisição ao GitHub");
        }
      }
      if (total == 0) {
        throw new IngestionException("TARBALL_INVALID", "Tarball inválido ou vazio");
      }
      String sha256 = HexFormat.of().formatHex(digest.digest());
      try {
        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(temp, target);
      }
      temp = null;
      return sha256;
    } catch (IngestionException e) {
      deleteQuietly(temp);
      throw e;
    } catch (IOException | NoSuchAlgorithmException e) {
      deleteQuietly(temp);
      throw new IngestionException("INGESTION_FAILED", "Falha na ingestão");
    }
  }

  private GitHubResponse getWithRedirects(URI initial, String accept) {
    URI current = initial;
    int maxRedirects = Math.max(0, githubProperties.getMaxRedirects());
    for (int redirects = 0; ; redirects++) {
      validateAllowedUri(current);
      GitHubResponse response;
      try {
        response =
            transport.get(
                current, Map.of("Accept", accept, "User-Agent", "mirante"));
      } catch (IOException e) {
        throw new IngestionException("GITHUB_REQUEST_FAILED", "Falha na requisição ao GitHub");
      }
      int status = response.status();
      if (status >= 300 && status < 400) {
        String location = response.header("Location");
        response.close();
        if (redirects >= maxRedirects || location == null || location.isBlank()) {
          throw new IngestionException("GITHUB_REDIRECT_INVALID", "Redirecionamento inválido");
        }
        URI next;
        try {
          next = current.resolve(location);
        } catch (IllegalArgumentException e) {
          throw new IngestionException("GITHUB_REDIRECT_INVALID", "Redirecionamento inválido");
        }
        validateAllowedUri(next);
        current = next;
        continue;
      }
      return response;
    }
  }

  private static void validateAllowedUri(URI uri) {
    if (uri == null
        || !"https".equals(uri.getScheme())
        || uri.getHost() == null
        || !ALLOWED_HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT))
        || uri.getPort() != -1
        || uri.getRawUserInfo() != null
        || uri.getRawFragment() != null) {
      throw new IngestionException("GITHUB_REDIRECT_INVALID", "Redirecionamento inválido");
    }
  }

  private static byte[] readCapped(InputStream body, int maxBytes) {
    if (body == null) {
      throw new IngestionException("GITHUB_REQUEST_FAILED", "Falha na requisição ao GitHub");
    }
    try {
      byte[] bytes = body.readNBytes(maxBytes + 1);
      if (bytes.length > maxBytes) {
        throw new IngestionException("GITHUB_REQUEST_FAILED", "Falha na requisição ao GitHub");
      }
      return bytes;
    } catch (IOException e) {
      throw new IngestionException("GITHUB_REQUEST_FAILED", "Falha na requisição ao GitHub");
    }
  }

  private void markFailedQuietly(UUID snapshotId, String code) {
    try {
      transactions.executeWithoutResult(
          status ->
              snapshots
                  .findById(snapshotId)
                  .ifPresent(
                      snapshot -> {
                        if ("ready".equals(snapshot.status)) return;
                        snapshot.status = "failed";
                        snapshot.updatedAt = Instant.now();
                        snapshots.save(snapshot);
                      }));
    } catch (RuntimeException e) {
      log.warn(
          "Falha ao marcar snapshot como failed ({}, {})",
          code,
          e.getClass().getSimpleName());
    }
  }

  private void cleanupStagingQuietly(UUID snapshotId) {
    try {
      storage.deleteIngestionStaging(snapshotId);
    } catch (RuntimeException e) {
      log.warn(
          "Falha ao limpar staging de ingestão ({})", e.getClass().getSimpleName());
    }
  }

  private void cleanupFailureQuietly(UUID snapshotId) {
    cleanupStagingQuietly(snapshotId);
    deleteSnapshotQuietly(snapshotId);
  }

  private void deleteSnapshotQuietly(UUID snapshotId) {
    try {
      storage.deleteSnapshotDirectory(snapshotId);
    } catch (RuntimeException e) {
      log.warn(
          "Falha ao limpar snapshot parcial ({})", e.getClass().getSimpleName());
    }
  }

  private static void deleteQuietly(Path path) {
    if (path == null) return;
    try {
      Files.deleteIfExists(path);
    } catch (IOException ignored) {
      // limpeza best effort
    }
  }

  private record TarballDownload(String sha256) {}
}
