package com.mirante.platform;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Quotas do usuário autenticado para o dashboard (F4a). */
@RestController
@RequestMapping("/api/account")
public class AccountLimitsController {

  private final AccountLimitsService service;
  private final CurrentUserService currentUser;

  public AccountLimitsController(AccountLimitsService service, CurrentUserService currentUser) {
    this.service = service;
    this.currentUser = currentUser;
  }

  @GetMapping("/limits")
  public PlatformDtos.AccountLimitsView limits(Authentication authentication) {
    return service.limits(currentUser.requireUserId(authentication));
  }
}
