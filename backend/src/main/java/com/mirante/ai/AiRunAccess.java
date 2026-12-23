package com.mirante.ai;

import com.mirante.api.ApiException;
import com.mirante.api.ApiQueryRepository;
import com.mirante.persistence.entity.AnalysisRun;
import com.mirante.persistence.repository.AnalysisRunRepository;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Checagem de ownership e publicação do run para a superfície de IA (404/409/401). */
@Service
public class AiRunAccess {

  private final ApiQueryRepository queries;
  private final AnalysisRunRepository runs;

  public AiRunAccess(ApiQueryRepository queries, AnalysisRunRepository runs) {
    this.queries = queries;
    this.runs = runs;
  }

  public AnalysisRun requireOwned(UUID ownerId, UUID runId) {
    if (ownerId == null) {
      throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Autenticação obrigatória");
    }
    if (runId == null || !queries.ownsRun(runId, ownerId)) {
      throw runNotFound();
    }
    return runs.findById(runId).orElseThrow(AiRunAccess::runNotFound);
  }

  public AnalysisRun requireSucceeded(AnalysisRun run) {
    if (run == null || !"succeeded".equals(run.status)) {
      throw new ApiException(
          HttpStatus.CONFLICT, "RUN_NOT_SUCCEEDED", "Análise ainda não publicada");
    }
    return run;
  }

  private static ApiException runNotFound() {
    return new ApiException(HttpStatus.NOT_FOUND, "RUN_NOT_FOUND", "Run não encontrado");
  }
}
