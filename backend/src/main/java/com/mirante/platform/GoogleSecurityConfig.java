package com.mirante.platform;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

/** Segurança de produção/default: somente Google OIDC, sem login simulado. */
@Configuration
@Profile("!local & !test")
public class GoogleSecurityConfig {

  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http,
      SecurityErrorWriter writer,
      SecurityContextRepository securityContextRepository,
      CookieCsrfTokenRepository csrfTokenRepository,
      GoogleOAuth2UserService googleOAuth2UserService,
      @Value("${app.auth.success-redirect-url:/api/auth/me}") String successRedirectUrl)
      throws Exception {
    SecurityConfigSupport.applyBase(
        http, writer, securityContextRepository, csrfTokenRepository, false);
    http.authorizeHttpRequests(
            auth ->
                auth.requestMatchers(
                        "/actuator/health",
                        "/actuator/info",
                        "/error",
                        "/oauth2/**",
                        "/login/**")
                    .permitAll()
                    .anyRequest()
                    .authenticated())
        .oauth2Login(
            oauth ->
                oauth
                    .userInfoEndpoint(u -> u.userService(googleOAuth2UserService))
                    .defaultSuccessUrl(successRedirectUrl, true)
                    .failureHandler(
                        (request, response, exception) ->
                            writer.write(
                                response,
                                HttpStatus.UNAUTHORIZED,
                                "UNAUTHENTICATED",
                                "Falha na autenticação")));
    return http.build();
  }
}
