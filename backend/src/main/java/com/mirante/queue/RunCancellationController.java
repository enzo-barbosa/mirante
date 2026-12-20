package com.mirante.queue;

import com.mirante.api.ApiDtos;
import com.mirante.api.ApiQueryService;
import com.mirante.platform.CurrentUserService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Cancelamento de análise: sessão + CSRF (filtro) + ownership no serviço. */
@RestController
@RequestMapping("/api/runs/{runId}")
public class RunCancellationController {

  private final RunCancellationService cancellation;
  private final ApiQueryService queryService;
  private final CurrentUserService currentUser;

  public RunCancellationController(
      RunCancellationService cancellation,
      ApiQueryService queryService,
      CurrentUserService currentUser) {
    this.cancellation = cancellation;
    this.queryService = queryService;
    this.currentUser = currentUser;
  }

  @PostMapping("/cancel")
  public ResponseEntity<ApiDtos.RunStatusView> cancel(
      @PathVariable UUID runId, Authentication authentication) {
    UUID ownerId = currentUser.requireUserId(authentication);
    RunCancellationService.CancelResult result = cancellation.requestCancel(ownerId, runId);
    ApiDtos.RunStatusView view = queryService.runStatus(runId);
    return ResponseEntity.status(result.async() ? HttpStatus.ACCEPTED : HttpStatus.OK)
        .body(view);
  }
}
