package com.mirante.ai;

import com.mirante.api.ApiException;
import com.mirante.persistence.entity.AnalysisRun;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Orquestra explicação de alvo: cache, contexto, quota, provedor, validação e persistência. */
@Service
public class AiExplanationService {

  private static final Logger log = LoggerFactory.getLogger(AiExplanationService.class);
  private static final Set<String> TARGET_KINDS = Set.of("module", "flow", "finding");

  private final AiProperties properties;
  private final AiContextBuilder contextBuilder;
  private final ExplanationValidator validator;
  private final AiProviderClient providerClient;
  private final AiExplanationRepository explanations;
  private final AiQuotaService quotaService;
  private final AiRunAccess runAccess;
  private final ObjectMapper objectMapper;
  private final TransactionTemplate transactions;

  public AiExplanationService(
      AiProperties properties,
      AiContextBuilder contextBuilder,
      ExplanationValidator validator,
      AiProviderClient providerClient,
      AiExplanationRepository explanations,
      AiQuotaService quotaService,
      AiRunAccess runAccess,
      ObjectMapper objectMapper,
      PlatformTransactionManager transactionManager) {
    this.properties = properties;
    this.contextBuilder = contextBuilder;
    this.validator = validator;
    this.providerClient = providerClient;
    this.explanations = explanations;
    this.quotaService = quotaService;
    this.runAccess = runAccess;
    this.objectMapper = objectMapper;
    this.transactions = new TransactionTemplate(transactionManager);
  }

  public Explanation explain(UUID ownerId, UUID runId, AiDtos.ExplanationRequest request) {
    AnalysisRun run = runAccess.requireOwned(ownerId, runId);
    ValidatedRequest validated = validateRequest(request);
    if (!properties.isEnabled()) throw disabled();
    if (!Boolean.TRUE.equals(request.consent())) throw consentRequired();
    runAccess.requireSucceeded(run);

    String kind = validated.kind();
    String targetKey = validated.targetKey();
    String provider = properties.getProviderName();
    String model = properties.getModel();
    String promptVersion = Explanation.PROMPT_VERSION;
    String contextVersion = ContextManifest.CONTEXT_VERSION;

    Optional<Explanation> cached =
        explanations.find(
            runId, kind, targetKey, provider, model, promptVersion, contextVersion);
    if (cached.isPresent()) return cached.get();

    AiContext context;
    try {
      context =
          contextBuilder.build(
              runId, kind, targetKey, null, properties.getContextTokenBudget());
    } catch (AiContextException e) {
      throw mapContextFailure(e);
    }
    AiPrompts.Prompt prompt = AiPrompts.forContext(context, objectMapper);
    long startNanos = System.nanoTime();
    Instant startedAt = Instant.now();
    Instant deadline = startedAt.plus(properties.getTimeout());
    AiQuotaService.Reservation reservation =
        quotaService.reserve(
            ownerId,
            runId,
            kind,
            provider,
            model,
            prompt.estimatedTokens(),
            properties.getMaxOutputTokens(),
            startedAt);

    AiProviderClient.AiCompletion completion;
    try {
      Duration remaining = Duration.between(Instant.now(), deadline);
      if (remaining.isZero() || remaining.isNegative()) {
        throw new AiProviderException("Tempo limite de IA esgotado");
      }
      completion =
          providerClient.complete(
              new AiProviderClient.AiCompletionRequest(
                  model,
                  List.of(
                      new AiProviderClient.AiCompletionRequest.Message(
                          "system", prompt.system()),
                      new AiProviderClient.AiCompletionRequest.Message("user", prompt.user())),
                  properties.getMaxOutputTokens()),
              remaining);
      if (completion == null || completion.content() == null) {
        throw new AiProviderException("Resposta vazia do provedor de IA");
      }
    } catch (RuntimeException e) {
      recordFailure(reservation, null, runId, provider, model, startNanos, e);
      throw providerFailed();
    }

    JsonNode raw;
    try {
      raw = objectMapper.readTree(completion.content());
    } catch (Exception e) {
      recordFailure(reservation, completion, runId, provider, model, startNanos, e);
      throw providerFailed();
    }
    Explanation explanation;
    try {
      explanation =
          validator.validate(
              context,
              new Explanation.ModelInfo(provider, model),
              promptVersion,
              raw);
    } catch (RuntimeException e) {
      recordFailure(reservation, completion, runId, provider, model, startNanos, e);
      throw providerFailed();
    }
    return persistAndComplete(
        runId, explanation, reservation, completion, provider, model, startNanos);
  }

  public AiDtos.AiStatusView status(UUID ownerId, UUID runId) {
    AnalysisRun run = runAccess.requireOwned(ownerId, runId);
    runAccess.requireSucceeded(run);
    Instant now = Instant.now();
    AiQuotaService.DailyUsage daily = quotaService.dailyUsage(ownerId, now);
    return new AiDtos.AiStatusView(
        properties.isEnabled(),
        properties.getProviderName(),
        true,
        daily.requestsUsed(),
        properties.getDailyRequestsPerUser(),
        daily.tokensUsed(),
        properties.getDailyTokensPerUser(),
        quotaService.globalBudgetExhausted(now));
  }

  private Explanation persistAndComplete(
      UUID runId,
      Explanation explanation,
      AiQuotaService.Reservation reservation,
      AiProviderClient.AiCompletion completion,
      String provider,
      String model,
      long startNanos) {
    AiQuotaService.Completion success =
        quotaService.resolve(
            reservation, true, completion.promptTokens(), completion.completionTokens());
    try {
      Explanation result =
          transactions.execute(
              status -> {
                boolean inserted =
                    explanations.insertIfAbsent(
                        runId,
                        explanation,
                        success.promptTokens(),
                        success.completionTokens(),
                        success.costMicros(),
                        Instant.now());
                quotaService.recordCompletion(reservation, success);
                if (inserted) return explanation;
                return explanations
                    .find(
                        runId,
                        explanation.kind(),
                        explanation.targetKey(),
                        explanation.model().provider(),
                        explanation.model().modelId(),
                        explanation.promptVersion(),
                        explanation.contextManifest().contextVersion())
                    .orElse(explanation);
              });
      if (result == null) throw new IllegalStateException("Explicação não persistida");
      log.info(
          "aiExplanation runId={} kind={} provider={} model={} status={} tokens={} costMicros={} durationMs={}",
          runId,
          explanation.kind(),
          provider,
          model,
          explanation.status(),
          success.totalTokens(),
          success.costMicros(),
          elapsedMs(startNanos));
      return result;
    } catch (RuntimeException e) {
      log.error(
          "aiExplanationPersistFailed runId={} provider={} model={} error={}",
          runId,
          provider,
          model,
          e.getClass().getSimpleName());
      throw e;
    }
  }

  private void recordFailure(
      AiQuotaService.Reservation reservation,
      AiProviderClient.AiCompletion completion,
      UUID runId,
      String provider,
      String model,
      long startNanos,
      Throwable error) {
    try {
      AiQuotaService.Completion failed =
          quotaService.resolve(
              reservation,
              false,
              completion == null ? null : completion.promptTokens(),
              completion == null ? null : completion.completionTokens());
      quotaService.recordCompletion(reservation, failed);
    } catch (RuntimeException recordError) {
      log.error(
          "aiUsageRecordFailed runId={} error={}", runId, recordError.getClass().getSimpleName());
    }
    log.warn(
        "aiProviderFailed runId={} kind={} provider={} model={} durationMs={} error={}",
        runId,
        reservation.requestKind(),
        provider,
        model,
        elapsedMs(startNanos),
        error == null ? "AI_PROVIDER_FAILED" : error.getClass().getSimpleName());
  }

  private ValidatedRequest validateRequest(AiDtos.ExplanationRequest request) {
    if (request == null) throw invalid();
    String kind = request.kind() == null ? "" : request.kind().trim();
    if (!TARGET_KINDS.contains(kind)) throw invalid();
    String targetKey = request.targetKey();
    if (targetKey == null || targetKey.isBlank() || targetKey.length() > 512) throw invalid();
    return new ValidatedRequest(kind, targetKey);
  }

  private static ApiException mapContextFailure(AiContextException exception) {
    String code = exception.code();
    HttpStatus status =
        switch (code) {
          case "MODULE_NOT_FOUND", "FLOW_NOT_FOUND", "FINDING_NOT_FOUND", "RUN_NOT_FOUND" ->
              HttpStatus.NOT_FOUND;
          case "AI_PROVIDER_FAILED" -> HttpStatus.BAD_GATEWAY;
          default -> HttpStatus.BAD_REQUEST;
        };
    String message =
        switch (code) {
          case "MODULE_NOT_FOUND" -> "Módulo não encontrado";
          case "FLOW_NOT_FOUND" -> "Fluxo não encontrado";
          case "FINDING_NOT_FOUND" -> "Achado não encontrado";
          case "RUN_NOT_FOUND" -> "Run não encontrado";
          case "AI_PROVIDER_FAILED" -> "Falha ao consultar o provedor de IA";
          default -> "Parâmetro inválido";
        };
    return new ApiException(status, code, message);
  }

  private static ApiException disabled() {
    return new ApiException(
        HttpStatus.SERVICE_UNAVAILABLE, "AI_DISABLED", "Camada de IA desabilitada");
  }

  private static ApiException consentRequired() {
    return new ApiException(
        HttpStatus.BAD_REQUEST,
        "AI_CONSENT_REQUIRED",
        "Consentimento para envio ao provedor externo obrigatório");
  }

  private static ApiException invalid() {
    return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Parâmetro inválido");
  }

  private static ApiException providerFailed() {
    return new ApiException(
        HttpStatus.BAD_GATEWAY, "AI_PROVIDER_FAILED", "Falha ao consultar o provedor de IA");
  }

  private static long elapsedMs(long startNanos) {
    return Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
  }

  private record ValidatedRequest(String kind, String targetKey) {}
}
