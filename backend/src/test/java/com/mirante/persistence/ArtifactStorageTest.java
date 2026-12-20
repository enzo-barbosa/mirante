package com.mirante.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ArtifactStorageTest {

  @TempDir Path tempDir;

  private ArtifactStorage storage() {
    StorageProperties properties = new StorageProperties();
    properties.setRoot(tempDir);
    return new ArtifactStorage(properties);
  }

  @Test
  void storesFactsAtomicallyWithPathHashAndSize() throws Exception {
    ArtifactStorage storage = storage();
    UUID runId = UUID.randomUUID();
    String content = "{\"factsVersion\":\"v0\"}\n";
    ArtifactStorage.StoredArtifact stored =
        storage.storeFacts(runId, "java-analyzer", "0.1.0", "v0", content);

    assertThat(stored.kind()).isEqualTo("facts");
    assertThat(stored.producerId()).isEqualTo("java-analyzer");
    assertThat(stored.producerVersion()).isEqualTo("0.1.0");
    assertThat(stored.schemaVersion()).isEqualTo("v0");
    assertThat(stored.relPath()).isEqualTo("runs/" + runId + "/facts/java-analyzer-0.1.0.json");
    assertThat(stored.sizeBytes()).isEqualTo(content.getBytes(StandardCharsets.UTF_8).length);
    byte[] expected = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
    assertThat(stored.sha256()).isEqualTo(HexFormat.of().formatHex(expected));
    assertThat(storage.readArtifact(stored.relPath())).isEqualTo(content.getBytes(StandardCharsets.UTF_8));
    assertThat(storage.root().resolve(stored.relPath())).exists();
    assertThat(Files.list(storage.root().resolve("runs/" + runId + "/facts"))
            .map(p -> p.getFileName().toString())
            .toList())
        .containsExactly("java-analyzer-0.1.0.json");
    assertThat(storage.snapshotDirectory(UUID.fromString("00000000-0000-0000-0000-000000000001")))
        .isEqualTo(storage.root().resolve("snapshots/00000000-0000-0000-0000-000000000001"));

    assertThatThrownBy(() -> storage.storeFacts(runId, "java-analyzer", "0.1.0", "v0", content))
        .isInstanceOf(StorageException.class)
        .extracting(e -> ((StorageException) e).code())
        .isEqualTo("ARTIFACT_EXISTS");

    storage.deleteArtifact(stored.relPath());
    assertThat(storage.root().resolve(stored.relPath())).doesNotExist();
    assertThatThrownBy(() -> storage.readArtifact(stored.relPath()))
        .isInstanceOf(StorageException.class)
        .extracting(e -> ((StorageException) e).code())
        .isEqualTo("ARTIFACT_READ_FAILED");
  }

  @Test
  void rejectsInvalidSegmentsPathsAndNulls() {
    ArtifactStorage storage = storage();
    UUID runId = UUID.randomUUID();
    for (String bad : new String[] {"../x", "a/b", "a b", "", "..", "a?b"}) {
      assertThatThrownBy(() -> storage.storeFacts(runId, bad, "0.1.0", "v0", "{}"))
          .isInstanceOf(StorageException.class)
          .extracting(e -> ((StorageException) e).code())
          .isEqualTo("ARTIFACT_INVALID");
    }
    assertThatThrownBy(() -> storage.storeFacts(runId, "java-analyzer", "v/1", "v0", "{}"))
        .isInstanceOf(StorageException.class);
    assertThatThrownBy(() -> storage.storeFacts(runId, "java-analyzer", "0.1.0", "v0", null))
        .isInstanceOf(StorageException.class);
    assertThatThrownBy(() -> storage.storeFacts(null, "java-analyzer", "0.1.0", "v0", "{}"))
        .isInstanceOf(StorageException.class);
    for (String bad :
        new String[] {"/etc/passwd", "../x", "runs/../../x", "a\\b", "", "runs//x", "runs/./x"}) {
      assertThatThrownBy(() -> storage.readArtifact(bad))
          .isInstanceOf(StorageException.class)
          .extracting(e -> ((StorageException) e).code())
          .isEqualTo("ARTIFACT_INVALID");
    }
  }
}
