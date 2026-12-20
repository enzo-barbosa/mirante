package com.mirante.platform;

import com.mirante.api.ApiException;
import com.mirante.persistence.entity.AppUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Service;

/** Login simulado restrito aos perfis local/teste; cria sessão de servidor persistida. */
@Service
@Profile({"local", "test"})
public class LocalLoginService {

  private final AccountService accounts;
  private final SecurityContextRepository securityContextRepository;

  public LocalLoginService(
      AccountService accounts, SecurityContextRepository securityContextRepository) {
    this.accounts = accounts;
    this.securityContextRepository = securityContextRepository;
  }

  public PlatformDtos.UserView login(
      PlatformDtos.LocalLoginRequest body,
      HttpServletRequest request,
      HttpServletResponse response) {
    if (body == null || body.email() == null) throw invalid();
    String email;
    String displayName;
    try {
      email = AccountService.normalizeEmail(body.email());
      displayName = AccountService.normalizeDisplayName(body.displayName());
    } catch (IllegalArgumentException e) {
      throw invalid();
    }
    AppUser user;
    try {
      user = accounts.upsertGoogleUser("local:" + email, email, displayName);
    } catch (IllegalArgumentException e) {
      throw invalid();
    }
    MiranteUserPrincipal principal = MiranteUserPrincipal.from(user);
    var authentication =
        UsernamePasswordAuthenticationToken.authenticated(
            principal, null, principal.getAuthorities());

    HttpSession existing = request.getSession(false);
    if (existing != null) existing.invalidate();
    request.getSession(true);
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(authentication);
    SecurityContextHolder.setContext(context);
    securityContextRepository.saveContext(context, request, response);
    return new PlatformDtos.UserView(user.id, user.email, user.displayName);
  }

  private static ApiException invalid() {
    return new ApiException(
        HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parâmetro inválido");
  }
}
