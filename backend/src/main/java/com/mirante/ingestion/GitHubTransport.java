package com.mirante.ingestion;

import java.io.IOException;
import java.net.URI;
import java.util.Map;

/** Fronteira de transporte HTTP para GitHub, substituível por fake nos testes. */
public interface GitHubTransport {

  GitHubResponse get(URI uri, Map<String, String> headers) throws IOException;
}
