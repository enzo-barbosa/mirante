package com.mirante.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.mirante.persistence.entity.AppUser;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;

class GoogleOAuth2UserServiceTest {

  @Test
  void mapsGoogleAttributesToAccountAndMirantePrincipal() {
    AccountService accounts = mock(AccountService.class);
    OAuth2UserRequest request = mock(OAuth2UserRequest.class);
    OAuth2User googleUser =
        new DefaultOAuth2User(
            List.of(new SimpleGrantedAuthority("ROLE_USER")),
            Map.of("sub", "google-123", "email", "G@Example.com", "name", "Google User"),
            "sub");
    OAuth2UserService<OAuth2UserRequest, OAuth2User> delegate = ignored -> googleUser;
    UUID userId = UUID.randomUUID();
    when(accounts.upsertGoogleUser("google-123", "G@Example.com", "Google User"))
        .thenReturn(
            new AppUser(
                userId, "g@example.com", "Google User", "google-123", Instant.now()));

    OAuth2User principal =
        new GoogleOAuth2UserService(delegate, accounts).loadUser(request);

    assertThat(principal).isInstanceOf(MiranteUserPrincipal.class);
    MiranteUserPrincipal mirante = (MiranteUserPrincipal) principal;
    assertThat(mirante.id()).isEqualTo(userId);
    assertThat(mirante.googleSub()).isEqualTo("google-123");
    assertThat(mirante.email()).isEqualTo("g@example.com");
    assertThat(mirante.displayName()).isEqualTo("Google User");
    assertThat(mirante.getName()).isEqualTo("google-123");
    assertThat(mirante.getAuthorities())
        .extracting("authority")
        .containsExactly("ROLE_USER");
    assertThat(mirante.getAttributes())
        .containsEntry("sub", "google-123")
        .containsEntry("email", "g@example.com")
        .containsEntry("name", "Google User");
  }

  @Test
  void rejectsGoogleUserWithoutRequiredSub() {
    AccountService accounts = mock(AccountService.class);
    OAuth2UserRequest request = mock(OAuth2UserRequest.class);
    OAuth2User googleUser =
        new DefaultOAuth2User(
            List.of(new SimpleGrantedAuthority("ROLE_USER")),
            Map.of("email", "g@example.com", "name", "Google User"),
            "email");
    OAuth2UserService<OAuth2UserRequest, OAuth2User> delegate = ignored -> googleUser;

    assertThatThrownBy(() -> new GoogleOAuth2UserService(delegate, accounts).loadUser(request))
        .isInstanceOf(OAuth2AuthenticationException.class);
  }
}
