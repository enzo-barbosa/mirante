package com.mirante.platform;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Endpoint de login simulado, registrado somente nos perfis local/teste (nunca produção). */
@RestController
@RequestMapping("/api/auth")
@Profile({"local", "test"})
public class LocalLoginController {

  private final LocalLoginService service;

  public LocalLoginController(LocalLoginService service) {
    this.service = service;
  }

  @PostMapping("/local-login")
  public PlatformDtos.UserView localLogin(
      @RequestBody PlatformDtos.LocalLoginRequest body,
      HttpServletRequest request,
      HttpServletResponse response) {
    return service.login(body, request, response);
  }
}
