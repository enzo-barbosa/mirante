package com.mirante.platform;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.context.SecurityContextRepository;

/** Configuração comum de sessão, CSRF, logout e envelope de erro para os perfis de segurança. */
final class SecurityConfigSupport {

  private SecurityConfigSupport() {}

  static CookieCsrfTokenRepository csrfTokenRepository() {
    CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
    repository.setCookieCustomizer(cookie -> cookie.path("/").sameSite("Lax"));
    return repository;
  }

  static void applyBase(
      HttpSecurity http,
      SecurityErrorWriter writer,
      SecurityContextRepository securityContextRepository,
      CookieCsrfTokenRepository csrfTokenRepository,
      boolean ignoreLocalLoginCsrf) throws Exception {
    http.csrf(
            csrf -> {
              csrf.csrfTokenRepository(csrfTokenRepository)
                  .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler());
              if (ignoreLocalLoginCsrf) {
                csrf.ignoringRequestMatchers("/api/auth/local-login");
              }
            })
        .securityContext(sc -> sc.securityContextRepository(securityContextRepository))
        .logout(
            logout ->
                logout
                    .logoutUrl("/api/auth/logout")
                    .deleteCookies("SESSION")
                    .logoutSuccessHandler(
                        (request, response, authentication) ->
                            response.setStatus(HttpServletResponse.SC_NO_CONTENT)))
        .exceptionHandling(
            exception ->
                exception
                    .authenticationEntryPoint(
                        (request, response, authException) ->
                            writer.write(
                                response,
                                HttpStatus.UNAUTHORIZED,
                                "UNAUTHENTICATED",
                                "Autenticação obrigatória"))
                    .accessDeniedHandler(
                        (request, response, accessDeniedException) -> {
                          if (accessDeniedException instanceof CsrfException) {
                            writer.write(
                                response,
                                HttpStatus.FORBIDDEN,
                                "CSRF_INVALID",
                                "Token CSRF inválido");
                          } else {
                            writer.write(
                                response,
                                HttpStatus.FORBIDDEN,
                                "FORBIDDEN",
                                "Acesso negado");
                          }
                        }));
  }
}
