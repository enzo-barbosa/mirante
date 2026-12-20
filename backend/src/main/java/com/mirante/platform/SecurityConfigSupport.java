package com.mirante.platform;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.util.matcher.RequestMatcher;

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
    RequestMatcher csrfMatcher =
        request -> {
          Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
          boolean authenticated =
              authentication != null
                  && authentication.isAuthenticated()
                  && !(authentication instanceof AnonymousAuthenticationToken);
          if (!authenticated || !CsrfFilter.DEFAULT_CSRF_MATCHER.matches(request)) return false;
          return !(ignoreLocalLoginCsrf
              && "/api/auth/local-login".equals(request.getRequestURI()));
        };
    http.csrf(
            csrf ->
                csrf.csrfTokenRepository(csrfTokenRepository)
                    .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                    .requireCsrfProtectionMatcher(csrfMatcher))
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
