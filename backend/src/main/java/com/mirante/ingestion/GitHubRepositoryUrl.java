package com.mirante.ingestion;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Pattern;

/** URL pública do GitHub estritamente validada: https://github.com/owner/repo[/tree/ref]. */
public record GitHubRepositoryUrl(String owner, String repo, String ref) {

  private static final Pattern OWNER =
      Pattern.compile("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?$");
  private static final Pattern REPO = Pattern.compile("^[A-Za-z0-9._-]{1,100}$");
  private static final Pattern REF_SEGMENT = Pattern.compile("^[A-Za-z0-9._-]{1,100}$");
  private static final Pattern COMMIT_SHA = Pattern.compile("^[0-9a-f]{40}$");
  private static final int MAX_RAW_LENGTH = 512;
  private static final int MAX_REF_LENGTH = 200;

  public static GitHubRepositoryUrl parse(String raw) {
    if (raw == null || raw.isEmpty() || raw.length() > MAX_RAW_LENGTH) {
      throw invalid();
    }
    for (int i = 0; i < raw.length(); i++) {
      char c = raw.charAt(i);
      if (c <= 0x20 || c == 0x7f || c == '\\' || c == '%') throw invalid();
    }
    if (!raw.startsWith("https://github.com/")) throw invalid();
    URI uri;
    try {
      uri = URI.create(raw);
    } catch (IllegalArgumentException e) {
      throw invalid();
    }
    if (!"https".equals(uri.getScheme())
        || !"github.com".equals(uri.getHost())
        || uri.getPort() != -1
        || uri.getRawUserInfo() != null
        || uri.getRawQuery() != null
        || uri.getRawFragment() != null) {
      throw invalid();
    }
    String path = uri.getRawPath();
    if (path == null || path.length() < 2 || !path.startsWith("/") || path.endsWith("/")) {
      throw invalid();
    }
    String rest = path.substring(1);
    if (rest.isEmpty() || rest.contains("//")) throw invalid();
    String[] parts = rest.split("/", -1);
    if (parts.length < 2) throw invalid();
    String owner = parts[0];
    String repo = parts[1];
    if (!OWNER.matcher(owner).matches()
        || !REPO.matcher(repo).matches()
        || repo.equals(".")
        || repo.equals("..")
        || repo.contains("..")) {
      throw invalid();
    }
    String ref = null;
    if (parts.length > 2) {
      if (parts.length < 4 || !"tree".equals(parts[2])) throw invalid();
      String[] refParts = Arrays.copyOfRange(parts, 3, parts.length);
      for (String segment : refParts) {
        if (!REF_SEGMENT.matcher(segment).matches()
            || segment.equals(".")
            || segment.equals("..")) {
          throw invalid();
        }
      }
      ref = String.join("/", refParts);
      if (ref.length() > MAX_REF_LENGTH) throw invalid();
    }
    return new GitHubRepositoryUrl(owner, repo, ref);
  }

  public String normalizedUrl() {
    return "https://github.com/"
        + owner
        + "/"
        + repo
        + (ref == null ? "" : "/tree/" + ref);
  }

  public URI commitsApiUri() {
    String query =
        ref == null
            ? "per_page=1"
            : "sha="
                + URLEncoder.encode(ref, StandardCharsets.UTF_8)
                + "&per_page=1";
    return URI.create(
        "https://api.github.com/repos/" + owner + "/" + repo + "/commits?" + query);
  }

  public URI tarballUri(String commitSha) {
    if (commitSha == null || !COMMIT_SHA.matcher(commitSha).matches()) {
      throw new IllegalArgumentException("commit SHA inválido");
    }
    return URI.create(
        "https://codeload.github.com/" + owner + "/" + repo + "/tar.gz/" + commitSha);
  }

  public String commitUrl(String commitSha) {
    if (commitSha == null || !COMMIT_SHA.matcher(commitSha).matches()) {
      throw new IllegalArgumentException("commit SHA inválido");
    }
    return "https://github.com/" + owner + "/" + repo + "/commit/" + commitSha;
  }

  private static IllegalArgumentException invalid() {
    return new IllegalArgumentException("URL do GitHub inválida");
  }
}
