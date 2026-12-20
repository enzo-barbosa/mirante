package com.mirante.ingestion;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Persiste diagnósticos de ingestão em diagnostic dentro da transação do chamador. */
@Component
public class IngestionDiagnosticWriter {

  private final JdbcClient jdbc;
  private final ObjectMapper objectMapper;

  public IngestionDiagnosticWriter(JdbcClient jdbc, ObjectMapper objectMapper) {
    this.jdbc = jdbc;
    this.objectMapper = objectMapper;
  }

  public void write(UUID runId, List<ArchiveDiagnostic> diagnostics) {
    for (ArchiveDiagnostic diagnostic : diagnostics) {
      String detailsJson;
      try {
        Map<String, Object> details =
            diagnostic.details() == null ? Map.of() : diagnostic.details();
        detailsJson = objectMapper.writeValueAsString(details);
      } catch (RuntimeException e) {
        throw new IngestionException("INGESTION_FAILED", "Falha ao serializar diagnóstico");
      }
      jdbc.sql(
              """
              INSERT INTO diagnostic (run_id, code, severity, message, producer_id,
                producer_version, path, details)
              VALUES (:runId, :code, 'warning', :message, 'ingestion', '1', :path,
                CAST(:details AS jsonb))
              """)
          .param("runId", runId)
          .param("code", diagnostic.code())
          .param("message", diagnostic.message())
          .param("path", diagnostic.path())
          .param("details", detailsJson)
          .update();
    }
  }
}
