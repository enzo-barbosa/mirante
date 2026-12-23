package com.mirante.ai;

import com.mirante.platform.CurrentUserService;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Superfície HTTP de IA (F7b): owner-only, CSRF em mutações, run publicado. */
@RestController
@RequestMapping("/api/runs/{runId}")
public class AiController {

  private final AiExplanationService service;
  private final AiQuestionService questionService;
  private final CurrentUserService currentUser;

  public AiController(
      AiExplanationService service,
      AiQuestionService questionService,
      CurrentUserService currentUser) {
    this.service = service;
    this.questionService = questionService;
    this.currentUser = currentUser;
  }

  @PostMapping("/explanations")
  public Explanation explain(
      @PathVariable UUID runId,
      @RequestBody(required = false) AiDtos.ExplanationRequest request,
      Authentication authentication) {
    UUID ownerId = currentUser.requireUserId(authentication);
    return service.explain(ownerId, runId, request);
  }

  @PostMapping("/questions")
  public Explanation ask(
      @PathVariable UUID runId,
      @RequestBody(required = false) AiDtos.QuestionRequest request,
      Authentication authentication) {
    UUID ownerId = currentUser.requireUserId(authentication);
    return questionService.ask(ownerId, runId, request);
  }

  @GetMapping("/ai/status")
  public AiDtos.AiStatusView status(
      @PathVariable UUID runId, Authentication authentication) {
    UUID ownerId = currentUser.requireUserId(authentication);
    return service.status(ownerId, runId);
  }
}
