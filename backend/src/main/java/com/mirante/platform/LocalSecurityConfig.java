package com.mirante.platform;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

/** Segurança dos perfis local/teste: login simulado por POST e API autenticada por sessão. */
@Configuration
@Profile({"local", "test"})
public class LocalSecurityConfig {

  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http,
      SecurityErrorWriter writer,
      SecurityContextRepository securityContextRepository,
      CookieCsrfTokenRepository csrfTokenRepository)
      throws Exception {
    SecurityConfigSupport.applyBase(
        http, writer, securityContextRepository, csrfTokenRepository, true);
    http.authorizeHttpRequests(
        auth ->
            auth.requestMatchers(
                    "/actuator/health",
                    "/actuator/info",
                    "/error",
                    "/api/auth/local-login")
                .permitAll()
                .anyRequest()
                .authenticated());
    return http.build();
  }
}
