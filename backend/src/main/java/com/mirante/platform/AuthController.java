package com.mirante.platform;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Identidade da sessão atual; GET /me também emite/atualiza o cookie CSRF. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

  private final CurrentUserService currentUser;

  public AuthController(CurrentUserService currentUser) {
    this.currentUser = currentUser;
  }

  @GetMapping("/me")
  public PlatformDtos.UserView me(
      Authentication authentication, HttpServletRequest request) {
    MiranteUserPrincipal principal = currentUser.requirePrincipal(authentication);
    Object token = request.getAttribute(CsrfToken.class.getName());
    if (token instanceof CsrfToken csrfToken) {
      csrfToken.getToken();
    }
    return new PlatformDtos.UserView(
        principal.id(), principal.email(), principal.displayName());
  }
}
