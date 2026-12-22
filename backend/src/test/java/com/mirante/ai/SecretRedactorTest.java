package com.mirante.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SecretRedactorTest {

  @Test
  void redactsCredentialsAndSecretsPreservingStructure() {
    SecretRedactor.Result line =
        SecretRedactor.redact("  private String password = \"hunter2\";");
    assertThat(line.text()).isEqualTo("  private String password = [REDACTADO];");
    assertThat(line.redactions()).isEqualTo(1);

    SecretRedactor.Result json =
        SecretRedactor.redact("{\"api_key\":\"abc123\",\"name\":\"visible\"}");
    assertThat(json.text()).contains("[REDACTADO]").doesNotContain("abc123");
    assertThat(json.text()).contains("\"name\":\"visible\"");

    SecretRedactor.Result header = SecretRedactor.redact("Authorization: Bearer abc");
    assertThat(header.text()).doesNotContain("abc");
    assertThat(header.text()).contains("[REDACTADO]");

    SecretRedactor.Result basic =
        SecretRedactor.redact("Authorization: Basic " + "dXNlcjpwYXNz");
    assertThat(basic.text()).doesNotContain("dXNlcjpwYXNz");
    assertThat(basic.text()).contains("[REDACTADO]");

    SecretRedactor.Result url =
        SecretRedactor.redact("jdbc:postgresql://user:" + "pw@db.local:5432/mirante");
    assertThat(url.text()).contains("[REDACTADO]@db.local:5432").doesNotContain("user:pw");

    String privateKeyHeader = "-----BEGIN " + "RSA PRIVATE KEY-----";
    assertThat(SecretRedactor.redact(privateKeyHeader).text()).isEqualTo("[REDACTADO]");
    String awsLike = "AKIA" + "ABCDEFGHIJKLMNOP";
    assertThat(SecretRedactor.redact("token " + awsLike).text()).doesNotContain("AKIA");
    String jwtLike = "eyJhbGciOi" + ".eyJzdWIiOi" + ".sig1234567890";
    assertThat(SecretRedactor.redact("Bearer " + jwtLike).text()).doesNotContain("eyJhbGciOi");
    String githubLike = "ghp_" + "abcdefghijklmnopqrstuvwxyz123456";
    assertThat(SecretRedactor.redact(githubLike).text()).isEqualTo("[REDACTADO]");
  }

  @Test
  void leavesOrdinaryCodeUntouched() {
    SecretRedactor.Result result = SecretRedactor.redact("if (count > 10) return total;");
    assertThat(result.text()).isEqualTo("if (count > 10) return total;");
    assertThat(result.redactions()).isZero();
  }

  @Test
  void redactsObjectsRecursivelyAndSortsKeys() {
    Map<String, Object> nested = new LinkedHashMap<>();
    nested.put("z", "token");
    nested.put("password", "secret-value");
    Map<String, Object> root = new LinkedHashMap<>();
    root.put("name", "visible");
    root.put("authorization", "Bearer ABC");
    root.put("nested", nested);
    root.put("items", List.of("Bearer XYZ", Map.of("apiKey", "k-123"), 42));

    SecretRedactor.ObjectResult result = SecretRedactor.redactObject(root);
    @SuppressWarnings("unchecked")
    Map<String, Object> value = (Map<String, Object>) result.value();
    assertThat(result.redactions()).isGreaterThanOrEqualTo(4);
    assertThat(new java.util.ArrayList<>(value.keySet()))
        .containsExactly("authorization", "items", "name", "nested");
    assertThat(value.get("authorization")).isEqualTo("[REDACTADO]");
    @SuppressWarnings("unchecked")
    Map<String, Object> nestedValue = (Map<String, Object>) value.get("nested");
    assertThat(nestedValue.get("password")).isEqualTo("[REDACTADO]");
    assertThat(nestedValue.get("z")).isEqualTo("token");
    assertThat(String.valueOf(value.get("items"))).doesNotContain("Bearer XYZ").doesNotContain("k-123");
  }

  @Test
  void sensitivePathAllowlistAndEdgeCases() {
    assertThat(SecretRedactor.isSensitivePath(null)).isTrue();
    assertThat(SecretRedactor.isSensitivePath("")).isTrue();
    assertThat(SecretRedactor.isSensitivePath(".env")).isTrue();
    assertThat(SecretRedactor.isSensitivePath("config/.env.local")).isTrue();
    assertThat(SecretRedactor.isSensitivePath("keys/app.pem")).isTrue();
    assertThat(SecretRedactor.isSensitivePath("certs/client.jks")).isTrue();
    assertThat(SecretRedactor.isSensitivePath("home/id_rsa.pub")).isTrue();
    assertThat(SecretRedactor.isSensitivePath("config/credentials.json")).isTrue();
    assertThat(SecretRedactor.isSensitivePath("src/SecretService.java")).isTrue();
    assertThat(SecretRedactor.isSensitivePath("src/main/java/com/example/OrderService.java")).isFalse();
    assertThat(SecretRedactor.isSensitivePath("application.yml")).isFalse();
    assertThat(SecretRedactor.redact("").text()).isEmpty();
    assertThat(SecretRedactor.redact(null).text()).isEmpty();
    assertThat(SecretRedactor.redactObject(null).value()).isNull();
    assertThat(SecretRedactor.isSensitiveKey(null)).isFalse();
    assertThat(SecretRedactor.isSensitiveKey("tokenCount")).isFalse();
    assertThat(SecretRedactor.isSensitiveKey("refreshToken")).isTrue();
  }
}
