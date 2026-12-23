package com.mirante.ai;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

/** Contrato de apoio à avaliação opt-in da IA (gold set, métricas, relatório e seed). */
final class AiEvaluationSupport {

  static final int REPORT_VERSION = 1;
  static final String DEFAULT_GOLD_SET_RESOURCE = "src/test/resources/fixtures/ai/gold-set.json";
  static final String DEFAULT_REPORT_PATH = "target/ai-eval/report.json";

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final Set<String> TARGET_KINDS = Set.of("module", "flow", "finding");
  private static final Set<String> KINDS = Set.of("module", "flow", "finding", "question");
  private static final Set<String> STATUSES = Set.of("answered", "insufficient_evidence");
  private static final Pattern INVALID_CITATIONS_GAP =
      Pattern.compile("^(\\d+) citação\\(ões\\) inválida\\(s\\) descartada\\(s\\)$");
  private static final Pattern DROPPED_CLAIMS_GAP =
      Pattern.compile("^(\\d+) afirmação\\(ões\\) sem citação válida descartada\\(s\\)$");

  private AiEvaluationSupport() {}

  record GoldSet(int version, String name, List<GoldCase> cases) {
    GoldSet {
      cases = cases == null ? List.of() : List.copyOf(cases);
      name = name == null ? "" : name.trim();
      if (version <= 0) throw new IllegalArgumentException("versão inválida do gold set");
      if (name.isBlank()) throw new IllegalArgumentException("nome inválido do gold set");
      if (cases.isEmpty()) throw new IllegalArgumentException("gold set sem casos");
      Set<String> ids = new HashSet<>();
      for (GoldCase item : cases) {
        if (!ids.add(item.id())) {
          throw new IllegalArgumentException("id duplicado no gold set: " + item.id());
        }
      }
    }
  }

  record GoldCase(
      String id,
      String kind,
      String selector,
      String question,
      String expectedStatus,
      List<String> expectedEvidencePaths) {
    GoldCase {
      id = id == null ? "" : id.trim();
      kind = kind == null ? "" : kind.trim();
      selector = selector == null ? null : selector.trim();
      expectedStatus = expectedStatus == null ? "" : expectedStatus.trim();
      expectedEvidencePaths =
          expectedEvidencePaths == null ? List.of() : List.copyOf(expectedEvidencePaths);
      if (id.isBlank() || id.length() > 80) throw new IllegalArgumentException("id inválido");
      if (!KINDS.contains(kind)) throw new IllegalArgumentException("kind inválido: " + kind);
      if (!STATUSES.contains(expectedStatus)) {
        throw new IllegalArgumentException("expectedStatus inválido: " + expectedStatus);
      }
      if ("question".equals(kind)) {
        if (question == null
            || question.isBlank()
            || question.length() > AiContextBuilder.MAX_QUESTION_CHARS) {
          throw new IllegalArgumentException("pergunta inválida no caso " + id);
        }
        if (selector != null && !selector.isBlank()) {
          throw new IllegalArgumentException("selector não se aplica a pergunta: " + id);
        }
        selector = null;
      } else {
        if (question != null && !question.isBlank()) {
          throw new IllegalArgumentException("question não se aplica a alvo: " + id);
        }
        if (!"first".equals(selector)) {
          throw new IllegalArgumentException("selector inválido no caso " + id);
        }
      }
      List<String> paths = new ArrayList<>();
      for (String path : expectedEvidencePaths) {
        if (path == null || path.isBlank()) {
          throw new IllegalArgumentException("caminho esperado vazio no caso " + id);
        }
        paths.add(path.trim());
      }
      expectedEvidencePaths = List.copyOf(paths);
      if ("answered".equals(expectedStatus) && expectedEvidencePaths.isEmpty()) {
        throw new IllegalArgumentException("caso answered sem evidência esperada: " + id);
      }
    }

    boolean isQuestion() {
      return "question".equals(kind);
    }
  }

  record GapCounts(int invalidCitations, int droppedClaims) {}

  record UsageTotals(
      long promptTokens, long completionTokens, long totalTokens, long costMicros) {
    UsageTotals subtract(UsageTotals before) {
      return new UsageTotals(
          Math.max(0L, promptTokens - before.promptTokens()),
          Math.max(0L, completionTokens - before.completionTokens()),
          Math.max(0L, totalTokens - before.totalTokens()),
          Math.max(0L, costMicros - before.costMicros()));
    }
  }

  record CaseResult(
      String id,
      String kind,
      String status,
      String expectedStatus,
      int claims,
      int citations,
      int validCitations,
      int invalidReturnedCitations,
      int discardedInvalidCitations,
      int discardedClaims,
      int claimsWithoutCitations,
      int nonexistentEvidenceIds,
      int providerCalls,
      int toolCalls,
      boolean expectedEvidenceHit,
      long promptTokens,
      long completionTokens,
      long totalTokens,
      long costMicros,
      long durationMs,
      List<String> failures) {
    CaseResult {
      failures = failures == null ? List.of() : List.copyOf(failures);
    }
  }

  record Report(
      int reportVersion,
      String goldSet,
      int goldSetVersion,
      String provider,
      String model,
      String targetPromptVersion,
      String questionPromptVersion,
      int casesTotal,
      int casesAnswered,
      int casesInsufficientEvidence,
      int totalClaims,
      int totalCitations,
      int validCitations,
      int discardedInvalidCitations,
      int discardedClaims,
      int claimsWithoutCitations,
      int nonexistentEvidenceIds,
      double citationValidityRate,
      int expectedEvidenceHits,
      double expectedEvidenceHitRate,
      long promptTokens,
      long completionTokens,
      long totalTokens,
      long costMicros,
      List<CaseResult> cases,
      List<String> failures) {
    Report {
      cases = cases == null ? List.of() : List.copyOf(cases);
      failures = failures == null ? List.of() : List.copyOf(failures);
    }
  }

  static GoldSet loadGoldSet(Path path) throws Exception {
    if (path == null || !Files.isRegularFile(path)) {
      throw new IllegalArgumentException("gold set ausente: " + path);
    }
    return parseGoldSet(Files.readString(path, StandardCharsets.UTF_8));
  }

  static GoldSet parseGoldSet(String json) throws Exception {
    return MAPPER.readValue(json, GoldSet.class);
  }

  static GapCounts parseGaps(List<String> gaps) {
    int invalidCitations = 0;
    int droppedClaims = 0;
    if (gaps == null) return new GapCounts(0, 0);
    for (String gap : gaps) {
      if (gap == null) continue;
      Matcher invalid = INVALID_CITATIONS_GAP.matcher(gap);
      if (invalid.matches()) {
        invalidCitations += Integer.parseInt(invalid.group(1));
        continue;
      }
      Matcher dropped = DROPPED_CLAIMS_GAP.matcher(gap);
      if (dropped.matches()) {
        droppedClaims += Integer.parseInt(dropped.group(1));
      }
    }
    return new GapCounts(invalidCitations, droppedClaims);
  }

  static String normalize(String value) {
    return value == null ? "" : value.replace("\r\n", "\n").replace('\r', '\n');
  }

  static boolean isQuoteVerbatim(String quote, String content) {
    if (quote == null || quote.isBlank() || quote.length() > 1000 || content == null) return false;
    return normalize(content).contains(normalize(quote));
  }

  static boolean matchesExpectedPath(String path, List<String> expectedPaths) {
    if (path == null || expectedPaths == null) return false;
    for (String expected : expectedPaths) {
      if (path.equals(expected) || path.endsWith("/" + expected)) return true;
    }
    return false;
  }

  static boolean hitsExpectedEvidence(
      java.util.Collection<String> evidenceIds,
      Map<String, String> evidencePaths,
      List<String> expectedPaths) {
    if (evidenceIds == null) return false;
    for (String evidenceId : evidenceIds) {
      if (matchesExpectedPath(evidencePaths.get(evidenceId), expectedPaths)) return true;
    }
    return false;
  }

  static String resolveTarget(JdbcClient jdbc, UUID runId, String kind) {
    if (!TARGET_KINDS.contains(kind)) {
      throw new IllegalArgumentException("tipo de alvo inválido: " + kind);
    }
    String sql =
        switch (kind) {
          case "module" ->
              "SELECT node_key FROM node WHERE run_id = :runId AND kind = 'module' ORDER BY node_key LIMIT 1";
          case "flow" ->
              "SELECT flow_key FROM flow WHERE run_id = :runId ORDER BY flow_key LIMIT 1";
          case "finding" ->
              "SELECT finding_key FROM finding WHERE run_id = :runId ORDER BY rule_id, finding_key LIMIT 1";
          default -> throw new IllegalStateException("kind não tratado: " + kind);
        };
    return jdbc.sql(sql)
        .param("runId", runId)
        .query(String.class)
        .optional()
        .orElseThrow(() -> new IllegalStateException("alvo sintético ausente para " + kind));
  }

  static Map<String, String> evidencePaths(JdbcClient jdbc, UUID runId) {
    Map<String, String> paths = new TreeMap<>();
    jdbc.sql("SELECT evidence_key, path FROM evidence WHERE run_id = :runId ORDER BY evidence_key")
        .param("runId", runId)
        .query(
            (rs, rowNum) -> {
              paths.put(rs.getString("evidence_key"), rs.getString("path"));
              return Boolean.TRUE;
            })
        .list();
    return paths;
  }

  static UsageTotals usageForRun(JdbcClient jdbc, UUID runId) {
    return jdbc.sql(
            "SELECT COALESCE(SUM(prompt_tokens), 0), COALESCE(SUM(completion_tokens), 0), "
                + "COALESCE(SUM(total_tokens), 0), COALESCE(SUM(cost_micros), 0) "
                + "FROM ai_usage WHERE run_id = :runId")
        .param("runId", runId)
        .query(
            (rs, rowNum) ->
                new UsageTotals(
                    rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)))
        .single();
  }

  static Report aggregate(
      GoldSet goldSet,
      String provider,
      String model,
      List<CaseResult> cases,
      List<String> failures) {
    List<CaseResult> safeCases = cases == null ? List.of() : List.copyOf(cases);
    List<String> allFailures = new ArrayList<>();
    if (failures != null) allFailures.addAll(failures);
    int answered = 0;
    int insufficient = 0;
    int claims = 0;
    int citations = 0;
    int validCitations = 0;
    int discardedInvalid = 0;
    int discardedClaims = 0;
    int claimsWithoutCitations = 0;
    int nonexistentEvidenceIds = 0;
    int expectedHits = 0;
    long promptTokens = 0;
    long completionTokens = 0;
    long totalTokens = 0;
    long costMicros = 0;
    for (CaseResult item : safeCases) {
      if ("answered".equals(item.status())) answered++;
      if ("insufficient_evidence".equals(item.status())) insufficient++;
      claims += item.claims();
      citations += item.citations();
      validCitations += item.validCitations();
      discardedInvalid += item.discardedInvalidCitations();
      discardedClaims += item.discardedClaims();
      claimsWithoutCitations += item.claimsWithoutCitations();
      nonexistentEvidenceIds += item.nonexistentEvidenceIds();
      if (item.expectedEvidenceHit()) expectedHits++;
      promptTokens += item.promptTokens();
      completionTokens += item.completionTokens();
      totalTokens += item.totalTokens();
      costMicros += item.costMicros();
      for (String failure : item.failures()) {
        allFailures.add(item.id() + ": " + failure);
      }
    }
    double validityDenominator = citations + discardedInvalid;
    double citationValidityRate =
        validityDenominator == 0 ? 1.0 : round4(validCitations / validityDenominator);
    double expectedEvidenceHitRate =
        safeCases.isEmpty() ? 0.0 : round4((double) expectedHits / safeCases.size());
    String goldSetName = goldSet == null ? "" : goldSet.name();
    int goldSetVersion = goldSet == null ? 0 : goldSet.version();
    return new Report(
        REPORT_VERSION,
        goldSetName,
        goldSetVersion,
        provider == null ? "" : provider,
        model == null ? "" : model,
        Explanation.PROMPT_VERSION,
        AiPrompts.QUESTION_PROMPT_VERSION,
        safeCases.size(),
        answered,
        insufficient,
        claims,
        citations,
        validCitations,
        discardedInvalid,
        discardedClaims,
        claimsWithoutCitations,
        nonexistentEvidenceIds,
        citationValidityRate,
        expectedHits,
        expectedEvidenceHitRate,
        promptTokens,
        completionTokens,
        totalTokens,
        costMicros,
        safeCases,
        allFailures);
  }

  static void writeReport(Path path, Report report, ObjectMapper mapper) throws Exception {
    Path target = path.toAbsolutePath();
    if (target.getParent() != null) Files.createDirectories(target.getParent());
    String json =
        (mapper == null ? MAPPER : mapper).writeValueAsString(report);
    Files.writeString(target, json + "\n", StandardCharsets.UTF_8);
  }

  static Path reportPathFromEnvironment() {
    String override = System.getenv("MIRANTE_AI_EVAL_OUTPUT");
    if (override == null || override.isBlank()) return Path.of(DEFAULT_REPORT_PATH);
    return Path.of(override.trim());
  }

  private static double round4(double value) {
    return Math.round(value * 10_000.0) / 10_000.0;
  }
}
