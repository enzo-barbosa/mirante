package com.mirante.platform;

import com.mirante.persistence.entity.AppUser;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;

/** Mapeia o usuário Google (sub/email/name) para app_user e devolve o principal Mirante. */
@Service
public class GoogleOAuth2UserService implements OAuth2UserService<OAuth2UserRequest, OAuth2User> {

  private final OAuth2UserService<OAuth2UserRequest, OAuth2User> delegate;
  private final AccountService accounts;

  @Autowired
  public GoogleOAuth2UserService(AccountService accounts) {
    this(new DefaultOAuth2UserService(), accounts);
  }

  GoogleOAuth2UserService(
      OAuth2UserService<OAuth2UserRequest, OAuth2User> delegate, AccountService accounts) {
    this.delegate = delegate;
    this.accounts = accounts;
  }

  @Override
  public OAuth2User loadUser(OAuth2UserRequest userRequest)
      throws OAuth2AuthenticationException {
    OAuth2User googleUser = delegate.loadUser(userRequest);
    Map<String, Object> attributes = googleUser.getAttributes();
    try {
      String sub = stringAttribute(attributes, "sub");
      String email = stringAttribute(attributes, "email");
      String name = attributes.get("name") == null ? null : attributes.get("name").toString();
      AppUser user = accounts.upsertGoogleUser(sub, email, name);
      return MiranteUserPrincipal.from(user);
    } catch (RuntimeException e) {
      throw new OAuth2AuthenticationException(
          new OAuth2Error("invalid_user_info"), "Perfil Google inválido");
    }
  }

  private static String stringAttribute(Map<String, Object> attributes, String key) {
    Object value = attributes.get(key);
    if (value == null) throw new IllegalArgumentException("atributo Google ausente");
    return value.toString();
  }
}
