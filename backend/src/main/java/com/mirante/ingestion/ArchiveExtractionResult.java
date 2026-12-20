package com.mirante.ingestion;

import java.util.List;

/** Resultado de extração segura de um snapshot (ZIP ou tarball). */
public record ArchiveExtractionResult(
    int files, long extractedBytes, List<ArchiveDiagnostic> diagnostics) {}
