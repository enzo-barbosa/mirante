package com.mirante.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GitHubRepositoryUrlTest {

  @Test
  void parsesCanonicalRepositoryAndTreeRefs() {
    GitHubRepositoryUrl repo = GitHubRepositoryUrl.parse("https://github.com/octocat/Hello-World");
    assertThat(repo.owner()).isEqualTo("octocat");
    assertThat(repo.repo()).isEqualTo("Hello-World");
    assertThat(repo.ref()).isNull();
    assertThat(repo.normalizedUrl()).isEqualTo("https://github.com/octocat/Hello-World");
    assertThat(repo.commitsApiUri().toString())
        .isEqualTo(
            "https://api.github.com/repos/octocat/Hello-World/commits?per_page=1");

    GitHubRepositoryUrl branch =
        GitHubRepositoryUrl.parse("https://github.com/octocat/Hello-World/tree/feature/x");
    assertThat(branch.ref()).isEqualTo("feature/x");
    assertThat(branch.normalizedUrl())
        .isEqualTo("https://github.com/octocat/Hello-World/tree/feature/x");
    assertThat(branch.commitsApiUri().toString())
        .isEqualTo(
            "https://api.github.com/repos/octocat/Hello-World/commits?sha=feature%2Fx&per_page=1");

    String sha = "0123456789abcdef0123456789abcdef01234567";
    assertThat(repo.tarballUri(sha).toString())
        .isEqualTo(
            "https://codeload.github.com/octocat/Hello-World/tar.gz/"
                + sha);
    assertThat(repo.commitUrl(sha))
        .isEqualTo("https://github.com/octocat/Hello-World/commit/" + sha);
    assertThatThrownBy(() -> repo.tarballUri("abc")).isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        " ",
        "http://github.com/a/b",
        "https://github.com.evil.com/a/b",
        "https://gitlab.com/a/b",
        "https://github.com@evil.com/a/b",
        "https://user@github.com/a/b",
        "https://github.com:443/a/b",
        "https://github.com/a/b?x=1",
        "https://github.com/a/b#frag",
        "https://github.com/a/b/",
        "https://github.com/a",
        "https://github.com/a/b/blob/main",
        "https://github.com/a/b/tree",
        "https://github.com/a/b/tree/",
        "https://github.com/a/b/tree/../x",
        "https://github.com/a/b/tree/a//b",
        "https://github.com/a/b/tree/a b",
        "https://github.com/-bad/repo",
        "https://github.com/a/b..c",
        "https://github.com/a/%2e%2e",
        "https://github.com/a/b/tree/%2e%2e",
        "https://github.com/a/b\\c",
        "https://github.com/../b",
        "https://github.com/a/.."
      })
  void rejectsInvalidUnsafeOrUnsupportedUrls(String raw) {
    assertThatThrownBy(() -> GitHubRepositoryUrl.parse(raw))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsNullOversizeAndLongComponents() {
    assertThatThrownBy(() -> GitHubRepositoryUrl.parse(null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> GitHubRepositoryUrl.parse("https://github.com/a/b/tree/" + "x".repeat(600)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> GitHubRepositoryUrl.parse("https://github.com/" + "a".repeat(40) + "/b"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> GitHubRepositoryUrl.parse("https://github.com/a/" + "b".repeat(101)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> GitHubRepositoryUrl.parse("https://github.com/a/b/tree/" + "x".repeat(201)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
