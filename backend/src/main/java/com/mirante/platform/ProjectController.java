package com.mirante.platform;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** CRUD de projetos do usuário autenticado; ownership no serviço (404 para terceiro). */
@RestController
@RequestMapping("/api/projects")
public class ProjectController {

  private final ProjectService service;
  private final CurrentUserService currentUser;

  public ProjectController(ProjectService service, CurrentUserService currentUser) {
    this.service = service;
    this.currentUser = currentUser;
  }

  @GetMapping
  public PlatformDtos.ProjectList list(Authentication authentication) {
    return service.list(currentUser.requireUserId(authentication));
  }

  @GetMapping("/{projectId}")
  public PlatformDtos.ProjectDetail detail(
      Authentication authentication, @PathVariable UUID projectId) {
    return service.detail(currentUser.requireUserId(authentication), projectId);
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public PlatformDtos.ProjectView create(
      Authentication authentication, @RequestBody PlatformDtos.CreateProjectRequest request) {
    UUID ownerId = currentUser.requireUserId(authentication);
    return service.create(ownerId, request == null ? null : request.name());
  }

  @DeleteMapping("/{projectId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(Authentication authentication, @PathVariable UUID projectId) {
    service.delete(currentUser.requireUserId(authentication), projectId);
  }
}
