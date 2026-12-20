package com.mirante.ingestion;

import com.mirante.platform.CurrentUserService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Submissão de snapshot ZIP/GitHub autenticada (F3b/F3c); execução assíncrona pelo worker (F3d). */
@RestController
@RequestMapping("/api/projects/{projectId}/snapshots")
public class IngestionController {

  private final ZipSubmissionService zipSubmissionService;
  private final GitHubSubmissionService githubSubmissionService;
  private final CurrentUserService currentUser;

  public IngestionController(
      ZipSubmissionService zipSubmissionService,
      GitHubSubmissionService githubSubmissionService,
      CurrentUserService currentUser) {
    this.zipSubmissionService = zipSubmissionService;
    this.githubSubmissionService = githubSubmissionService;
    this.currentUser = currentUser;
  }

  @PostMapping(value = "/zip", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.ACCEPTED)
  public IngestionDtos.SubmissionView uploadZip(
      @PathVariable UUID projectId,
      @RequestParam(name = "file", required = false) MultipartFile file,
      Authentication authentication) {
    UUID ownerId = currentUser.requireUserId(authentication);
    return zipSubmissionService.submitZip(ownerId, projectId, file);
  }

  @PostMapping(value = "/github", consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.ACCEPTED)
  public IngestionDtos.SubmissionView submitGithub(
      @PathVariable UUID projectId,
      @RequestBody IngestionDtos.GitHubUrlRequest request,
      Authentication authentication) {
    UUID ownerId = currentUser.requireUserId(authentication);
    return githubSubmissionService.submit(
        ownerId, projectId, request == null ? null : request.url());
  }
}
