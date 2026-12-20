package com.mirante.platform;

import com.mirante.persistence.entity.AppUser;
import com.mirante.persistence.repository.AppUserRepository;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Conta de usuário: cria/atualiza por `google_sub` (Google ou login simulado local/teste). */
@Service
public class AccountService {

  private static final Pattern EMAIL =
      Pattern.compile("^[^@\\s\\p{Cntrl}]{1,64}@[^@\\s\\p{Cntrl}]{1,190}$");

  private final AppUserRepository users;

  public AccountService(AppUserRepository users) {
    this.users = users;
  }

  @Transactional
  public AppUser upsertGoogleUser(String googleSub, String email, String displayName) {
    String sub = normalizeSub(googleSub);
    String normalizedEmail = normalizeEmail(email);
    String normalizedName = normalizeDisplayName(displayName);
    AppUser user = users.findByGoogleSub(sub).orElse(null);
    if (user == null) {
      user =
          new AppUser(
              UUID.randomUUID(), normalizedEmail, normalizedName, sub, Instant.now());
    } else {
      user.email = normalizedEmail;
      if (normalizedName != null) user.displayName = normalizedName;
    }
    return users.save(user);
  }

  static String normalizeSub(String value) {
    if (value == null) throw new IllegalArgumentException("google_sub ausente");
    String normalized = value.trim();
    if (normalized.isEmpty()
        || normalized.length() > 512
        || normalized.chars().anyMatch(Character::isISOControl)) {
      throw new IllegalArgumentException("google_sub inválido");
    }
    return normalized;
  }

  static String normalizeEmail(String value) {
    if (value == null) throw new IllegalArgumentException("email ausente");
    String normalized = value.trim().toLowerCase(Locale.ROOT);
    if (!EMAIL.matcher(normalized).matches()) {
      throw new IllegalArgumentException("email inválido");
    }
    return normalized;
  }

  static String normalizeDisplayName(String value) {
    if (value == null) return null;
    String normalized = value.trim();
    if (normalized.isEmpty()) return null;
    if (normalized.length() > 200 || normalized.chars().anyMatch(Character::isISOControl)) {
      throw new IllegalArgumentException("displayName inválido");
    }
    return normalized;
  }
}
