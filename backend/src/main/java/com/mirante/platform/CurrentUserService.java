package com.mirante.platform;

import com.mirante.api.ApiException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

/** Resolve o principal Mirante da requisição autenticada. */
@Service
public class CurrentUserService {

  public MiranteUserPrincipal requirePrincipal(Authentication authentication) {
    if (authentication == null
        || !authentication.isAuthenticated()
        || !(authentication.getPrincipal() instanceof MiranteUserPrincipal principal)) {
      throw unauthenticated();
    }
    return principal;
  }

  public UUID requireUserId(Authentication authentication) {
    return requirePrincipal(authentication).id();
  }

  public UUID requireUserId() {
    return requirePrincipal(SecurityContextHolder.getContext().getAuthentication()).id();
  }

  private static ApiException unauthenticated() {
    return new ApiException(
        HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Autenticação obrigatória");
  }
}
