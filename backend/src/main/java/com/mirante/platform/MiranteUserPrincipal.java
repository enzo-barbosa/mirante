package com.mirante.platform;

import com.mirante.persistence.entity.AppUser;
import java.io.Serial;
import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.user.OAuth2User;

/** Principal autenticado persistido na sessão do servidor (serializável para Spring Session JDBC). */
public class MiranteUserPrincipal implements OAuth2User, Serializable {

  @Serial private static final long serialVersionUID = 1L;

  private static final List<GrantedAuthority> AUTHORITIES =
      List.of(new SimpleGrantedAuthority("ROLE_USER"));

  private final UUID id;
  private final String googleSub;
  private final String email;
  private final String displayName;

  public MiranteUserPrincipal(UUID id, String googleSub, String email, String displayName) {
    this.id = id;
    this.googleSub = googleSub;
    this.email = email;
    this.displayName = displayName;
  }

  public static MiranteUserPrincipal from(AppUser user) {
    return new MiranteUserPrincipal(
        user.id, user.googleSub, user.email, user.displayName);
  }

  public UUID id() {
    return id;
  }

  public String googleSub() {
    return googleSub;
  }

  public String email() {
    return email;
  }

  public String displayName() {
    return displayName;
  }

  @Override
  public Map<String, Object> getAttributes() {
    return Map.of(
        "sub", googleSub == null ? "" : googleSub,
        "email", email == null ? "" : email,
        "name", displayName == null ? "" : displayName);
  }

  @Override
  public Collection<? extends GrantedAuthority> getAuthorities() {
    return AUTHORITIES;
  }

  @Override
  public String getName() {
    return googleSub;
  }
}
