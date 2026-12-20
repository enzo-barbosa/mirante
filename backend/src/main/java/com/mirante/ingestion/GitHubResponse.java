package com.mirante.ingestion;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

/** Resposta HTTP streaming do GitHub; fechar fecha o corpo/conexão. */
public record GitHubResponse(
    int status, Map<String, List<String>> headers, InputStream body)
    implements AutoCloseable {

  public String header(String name) {
    if (headers == null) return null;
    for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
      if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) {
        List<String> values = entry.getValue();
        return values == null || values.isEmpty() ? null : values.get(0);
      }
    }
    return null;
  }

  @Override
  public void close() {
    if (body == null) return;
    try {
      body.close();
    } catch (IOException ignored) {
      // fechamento best effort
    }
  }
}
