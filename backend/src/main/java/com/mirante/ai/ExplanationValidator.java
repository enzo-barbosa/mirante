package com.mirante.ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/** Valida a resposta simulada/gerada contra o contexto e monta a `Explanation` v0. */
@Service
public class ExplanationValidator {

  static final int MAX_CLAIMS = 20;
  static final int MAX_CITATIONS_PER_CLAIM = 8;
  static final int MAX_CLAIM_CHARS = 1000;
  static final int MAX_QUOTE_CHARS = 1000;
  static final int MAX_EVIDENCE_ID_CHARS = 128;
  static final int MAX_GAPS = 20;
  static final int MAX_GAP_CHARS = 300;

  public Explanation validate(
      AiContext context,
      Explanation.ModelInfo model,
      String promptVersion,
      JsonNode rawResponse) {
    if (context == null || context.manifest() == null) {
      throw invalid("contexto ausente");
    }
    if (model == null || isBlank(model.provider()) || isBlank(model.modelId())) {
      throw invalid("modelo inválido");
    }
    if (isBlank(promptVersion) || promptVersion.length() > 64) {
      throw invalid("promptVersion inválida");
    }
    List<RawClaim> rawClaims = parse(rawResponse);

    Map<String, List<String>> evidenceTexts = new LinkedHashMap<>();
    for (AiContext.ContextEvidence evidence : context.evidence()) {
      evidenceTexts
          .computeIfAbsent(evidence.id(), ignored -> new ArrayList<>())
          .add(evidence.text());
    }
    Set<String> manifestEvidence = new LinkedHashSet<>(context.manifest().evidenceIds());

    List<Explanation.Claim> claims = new ArrayList<>();
    int invalidCitations = 0;
    int droppedClaims = 0;
    for (RawClaim rawClaim : rawClaims) {
      LinkedHashSet<Explanation.Citation> validCitations = new LinkedHashSet<>();
      for (RawCitation citation : rawClaim.citations()) {
        List<String> texts = evidenceTexts.get(citation.evidenceId());
        if (texts == null || !manifestEvidence.contains(citation.evidenceId())) {
          invalidCitations++;
          continue;
        }
        boolean verbatim = false;
        for (String text : texts) {
          if (isVerbatim(citation.quote(), text)) {
            verbatim = true;
            break;
          }
        }
        if (!verbatim) {
          invalidCitations++;
          continue;
        }
        validCitations.add(new Explanation.Citation(citation.evidenceId(), citation.quote()));
      }
      if (validCitations.isEmpty()) {
        droppedClaims++;
        continue;
      }
      claims.add(new Explanation.Claim(rawClaim.text(), List.copyOf(validCitations)));
    }

    List<String> gaps = new ArrayList<>(context.gaps());
    if (invalidCitations > 0) {
      gaps.add(invalidCitations + " citação(ões) inválida(s) descartada(s)");
    }
    if (droppedClaims > 0) {
      gaps.add(droppedClaims + " afirmação(ões) sem citação válida descartada(s)");
    }
    List<String> limitedGaps = limitGaps(gaps);
    boolean answered = !claims.isEmpty();
    return new Explanation(
        Explanation.SCHEMA_VERSION,
        context.kind(),
        context.targetKey(),
        answered ? Explanation.STATUS_ANSWERED : Explanation.STATUS_INSUFFICIENT_EVIDENCE,
        List.copyOf(claims),
        limitedGaps,
        answered ? null : Explanation.FALLBACK_NO_EVIDENCE,
        model,
        promptVersion,
        context.manifest());
  }

  private List<RawClaim> parse(JsonNode rawResponse) {
    if (rawResponse == null || !rawResponse.isObject()) throw invalidResponse();
    for (String field : rawResponse.propertyNames()) {
      if (!"claims".equals(field)) throw invalidResponse();
    }
    JsonNode claimsNode = rawResponse.get("claims");
    if (claimsNode == null || !claimsNode.isArray() || claimsNode.size() > MAX_CLAIMS) {
      throw invalidResponse();
    }
    List<RawClaim> claims = new ArrayList<>();
    for (JsonNode claimNode : claimsNode) {
      if (!claimNode.isObject()) throw invalidResponse();
      for (String field : claimNode.propertyNames()) {
        if (!field.equals("text") && !field.equals("citations")) throw invalidResponse();
      }
      JsonNode textNode = claimNode.get("text");
      JsonNode citationsNode = claimNode.get("citations");
      if (textNode == null
          || !textNode.isString()
          || citationsNode == null
          || !citationsNode.isArray()) {
        throw invalidResponse();
      }
      String text = textNode.asString();
      if (isBlank(text) || text.length() > MAX_CLAIM_CHARS) throw invalidResponse();
      if (citationsNode.size() < 1 || citationsNode.size() > MAX_CITATIONS_PER_CLAIM) {
        throw invalidResponse();
      }
      List<RawCitation> citations = new ArrayList<>();
      for (JsonNode citationNode : citationsNode) {
        if (!citationNode.isObject()) throw invalidResponse();
        for (String field : citationNode.propertyNames()) {
          if (!field.equals("evidenceId") && !field.equals("quote")) throw invalidResponse();
        }
        JsonNode evidenceIdNode = citationNode.get("evidenceId");
        JsonNode quoteNode = citationNode.get("quote");
        if (evidenceIdNode == null
            || !evidenceIdNode.isString()
            || quoteNode == null
            || !quoteNode.isString()) {
          throw invalidResponse();
        }
        String evidenceId = evidenceIdNode.asString();
        String quote = quoteNode.asString();
        if (isBlank(evidenceId)
            || evidenceId.length() > MAX_EVIDENCE_ID_CHARS
            || isBlank(quote)
            || quote.length() > MAX_QUOTE_CHARS) {
          throw invalidResponse();
        }
        citations.add(new RawCitation(evidenceId, quote));
      }
      claims.add(new RawClaim(text, List.copyOf(citations)));
    }
    return claims;
  }

  private static boolean isVerbatim(String quote, String content) {
    if (quote == null || content == null) return false;
    String normalizedQuote = normalizeNewlines(quote);
    String normalizedContent = normalizeNewlines(content);
    return !normalizedQuote.isEmpty() && normalizedContent.contains(normalizedQuote);
  }

  private static String normalizeNewlines(String value) {
    return value.replace("\r\n", "\n").replace('\r', '\n');
  }

  private static List<String> limitGaps(List<String> gaps) {
    List<String> result = new ArrayList<>();
    Set<String> seen = new LinkedHashSet<>();
    for (String gap : gaps) {
      if (result.size() >= MAX_GAPS) break;
      if (gap == null) continue;
      String cleaned = sanitizeGap(gap);
      if (cleaned.isEmpty() || !seen.add(cleaned)) continue;
      result.add(cleaned);
    }
    return List.copyOf(result);
  }

  private static String sanitizeGap(String gap) {
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < gap.length() && out.length() < MAX_GAP_CHARS; i++) {
      char c = gap.charAt(i);
      if (!Character.isISOControl(c)) out.append(c);
    }
    return out.toString().trim();
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  private static AiContextException invalid(String message) {
    return new AiContextException("INVALID_PARAMETER", message);
  }

  private static AiContextException invalidResponse() {
    return new AiContextException("AI_PROVIDER_FAILED", "Resposta do provedor inválida");
  }

  private record RawClaim(String text, List<RawCitation> citations) {}

  private record RawCitation(String evidenceId, String quote) {}
}
