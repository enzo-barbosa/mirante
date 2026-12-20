package com.mirante.ingestion;

import java.util.Map;

/** Diagnóstico de ingestão (limite/arquivo ignorado) persistido na tabela diagnostic. */
public record ArchiveDiagnostic(
    String code, String message, String path, Map<String, Object> details) {}
