package com.mirante.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ZipSubmissionServiceTest {

  @Test
  void sanitizesSourceReferenceToSafeBaseName() {
    assertThat(ZipSubmissionService.sanitizeSourceRef("C:\\fakepath\\Projeto.zip"))
        .isEqualTo("Projeto.zip");
    assertThat(ZipSubmissionService.sanitizeSourceRef("/tmp/dir/arquivo.zip"))
        .isEqualTo("arquivo.zip");
    assertThat(ZipSubmissionService.sanitizeSourceRef("  nome.zip  ")).isEqualTo("nome.zip");
    assertThat(ZipSubmissionService.sanitizeSourceRef(null)).isEqualTo("upload.zip");
    assertThat(ZipSubmissionService.sanitizeSourceRef("  ")).isEqualTo("upload.zip");
    assertThat(ZipSubmissionService.sanitizeSourceRef("../")).isEqualTo("upload.zip");
    assertThat(ZipSubmissionService.sanitizeSourceRef("a\nb\u0000.zip")).isEqualTo("ab.zip");
    assertThat(ZipSubmissionService.sanitizeSourceRef("x".repeat(200))).hasSize(120);
  }
}
