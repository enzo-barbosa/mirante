package com.mirante.ai;

import com.mirante.api.ApiException;
import com.mirante.persistence.entity.AnalysisRun;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Responde perguntas livres com ferramentas read-only, tool loop limitado e uso agregado. */
@Service
public class AiQuestionService {

  public static final int MAX_TOOL_EXECUTIONS = 4;

  private static final Logger log = LoggerFactory.getLogger(AiQuestionService.class);
  private static final String FINAL_INSTRUCTION =
      "O limite de ferramentas foi atingido. Responda agora somente com o JSON final usando as evidências já recebidas; não chame ferramentas.";

  private final AiProperties properties;
  private final AiContextBuilder contextBuilder;
  private final ExplanationValidator validator;
  private final AiProviderClient providerClient;
  private final AiToolService toolService;
  private final AiQuotaService quotaService;
  private final AiRunAccess runAccess;
  private final ObjectMapper objectMapper;

  public AiQuestionService(
      AiProperties properties,
      AiContextBuilder contextBuilder,
      ExplanationValidator validator,
      AiProviderClient providerClient,
      AiToolService toolService,
      AiQuotaService quotaService,
      AiRunAccess runAccess,
      ObjectMapper objectMapper) {
    this.properties = properties;
    this.contextBuilder = contextBuilder;
    this.validator = validator;
    this.providerClient = providerClient;
    this.toolService = toolService;
    this.quotaService = quotaService;
    this.runAccess = runAccess;
    this.objectMapper = objectMapper;
  }

  public Explanation ask(UUID ownerId, UUID runId, AiDtos.QuestionRequest request) {
    AnalysisRun run = runAccess.requireOwned(ownerId, runId);
    String question = validateQuestion(request);
    if (!properties.isEnabled()) throw disabled();
    if (!Boolean.TRUE.equals(request.consent())) throw consentRequired();
    runAccess.requireSucceeded(run);

    String provider = properties.getProviderName();
    String model = properties.getModel();
    AiContext initial;
    try {
      initial =
          contextBuilder.build(
              runId, "question", null, question, properties.getContextTokenBudget());
    } catch (AiContextException e) {
      throw mapContextFailure(e);
    }
    AiPrompts.Prompt prompt = AiPrompts.forQuestion(initial, objectMapper);
    List<AiProviderClient.AiCompletionRequest.ToolDefinition> toolDefinitions =
        toolService.definitions();
    List<AiProviderClient.AiCompletionRequest.Message> messages = new ArrayList<>();
    messages.add(new AiProviderClient.AiCompletionRequest.Message("system", prompt.system()));
    messages.add(new AiProviderClient.AiCompletionRequest.Message("user", prompt.user()));

    AiQuestionContext effective = new AiQuestionContext(initial);
    long startNanos = System.nanoTime();
    Instant startedAt = Instant.now();
    Instant deadline = startedAt.plus(properties.getTimeout());
    int initialPromptTokens =
        AiPrompts.estimateRequestTokens(messages, toolDefinitions, objectMapper);
    AiQuotaService.Reservation reservation =
        quotaService.reserve(
            ownerId,
            runId,
            "question",
            provider,
            model,
            initialPromptTokens,
            properties.getMaxOutputTokens(),
            startedAt);
    AiQuotaService.PendingCall pending = quotaService.initialPending(reservation);
    int toolStepsRemaining = MAX_TOOL_EXECUTIONS;
    int toolStepsUsed = 0;
    int totalPromptTokens = 0;
    int totalCompletionTokens = 0;
    long totalCostMicros = 0;

    while (true) {
      Duration remaining = Duration.between(Instant.now(), deadline);
      if (remaining.isZero() || remaining.isNegative()) {
        finalizeQuietly(reservation, false);
        logProviderFailure(runId, provider, model, startNanos, new AiProviderException("Tempo limite de IA esgotado"));
        throw providerFailed();
      }
      boolean offerTools = toolStepsRemaining > 0;
      List<AiProviderClient.AiCompletionRequest.ToolDefinition> toolsForCall =
          offerTools ? toolDefinitions : List.of();
      AiProviderClient.AiCompletion completion;
      try {
        completion =
            providerClient.complete(
                new AiProviderClient.AiCompletionRequest(
                    model, List.copyOf(messages), properties.getMaxOutputTokens(), toolsForCall, false),
                remaining);
        if (completion == null) throw new AiProviderException("Resposta vazia do provedor de IA");
      } catch (RuntimeException e) {
        finalizeQuietly(reservation, false);
        logProviderFailure(runId, provider, model, startNanos, e);
        throw providerFailed();
      }

      AiQuotaService.PendingCall settled =
          quotaService.settle(
              reservation, pending, completion.promptTokens(), completion.completionTokens());
      totalPromptTokens += settled.promptTokens();
      totalCompletionTokens += settled.completionTokens();
      totalCostMicros += settled.costMicros();

      if (completion.toolCalls().isEmpty()) {
        if (completion.content() == null || completion.content().isBlank()) {
          finalizeQuietly(reservation, false);
          logProviderFailure(
              runId, provider, model, startNanos, new AiProviderException("Resposta vazia do provedor de IA"));
          throw providerFailed();
        }
        Explanation explanation;
        try {
          JsonNode raw = objectMapper.readTree(completion.content());
          explanation =
              validator.validate(
                  effective.toContext(),
                  new Explanation.ModelInfo(provider, model),
                  AiPrompts.QUESTION_PROMPT_VERSION,
                  raw);
        } catch (Exception e) {
          finalizeQuietly(reservation, false);
          logProviderFailure(runId, provider, model, startNanos, e);
          throw providerFailed();
        }
        quotaService.finalizeStatus(reservation, true);
        log.info(
            "aiQuestion runId={} provider={} model={} status={} tokens={} costMicros={} toolSteps={} durationMs={}",
            runId,
            provider,
            model,
            explanation.status(),
            totalPromptTokens + totalCompletionTokens,
            totalCostMicros,
            toolStepsUsed,
            elapsedMs(startNanos));
        return explanation;
      }

      if (!offerTools) {
        finalizeQuietly(reservation, false);
        logProviderFailure(
            runId, provider, model, startNanos, new AiProviderException("Tool call acima do limite"));
        throw providerFailed();
      }

      messages.add(
          new AiProviderClient.AiCompletionRequest.Message(
              "assistant", completion.content(), completion.toolCalls(), null));
      for (AiProviderClient.ToolCall call : completion.toolCalls()) {
        AiToolOutcome outcome;
        if (toolStepsRemaining <= 0) {
          outcome =
              AiToolOutcome.error("TOOL_STEP_LIMIT", "Limite de passos de ferramenta atingido");
        } else {
          toolStepsRemaining--;
          toolStepsUsed++;
          outcome = toolService.execute(runId, call);
        }
        String responseJson = serialize(outcome.response());
        int responseTokens = AiPrompts.estimateTokens(responseJson);
        if (!effective.fits(responseTokens)) {
          AiToolOutcome budgetError =
              AiToolOutcome.error("TOOL_BUDGET_EXCEEDED", "Orçamento de contexto insuficiente");
          effective.markBudgetExceeded("ferramenta");
          responseJson = serialize(budgetError.response());
        } else {
          effective.add(outcome, responseTokens);
        }
        messages.add(
            new AiProviderClient.AiCompletionRequest.Message(
                "tool", responseJson, List.of(), call.id()));
      }

      if (toolStepsRemaining == 0) {
        messages.add(new AiProviderClient.AiCompletionRequest.Message("user", FINAL_INSTRUCTION));
      }
      if (Duration.between(Instant.now(), deadline).isNegative()
          || Duration.between(Instant.now(), deadline).isZero()) {
        finalizeQuietly(reservation, false);
        logProviderFailure(
            runId, provider, model, startNanos, new AiProviderException("Tempo limite de IA esgotado"));
        throw providerFailed();
      }
      int nextPromptTokens =
          AiPrompts.estimateRequestTokens(
              messages, toolStepsRemaining > 0 ? toolDefinitions : List.of(), objectMapper);
      AiQuotaService.PendingCall nextPending;
      try {
        nextPending = quotaService.pending(nextPromptTokens, properties.getMaxOutputTokens());
        quotaService.addPending(reservation, nextPending, Instant.now());
      } catch (RuntimeException e) {
        finalizeQuietly(reservation, false);
        if (e instanceof ApiException apiException) throw apiException;
        throw e;
      }
      pending = nextPending;
    }
  }

  private String validateQuestion(AiDtos.QuestionRequest request) {
    if (request == null) throw invalid();
    String question = request.question();
    if (question == null
        || question.isBlank()
        || question.length() > AiContextBuilder.MAX_QUESTION_CHARS) {
      throw invalid();
    }
    return question;
  }

  private String serialize(Object value) {
    try {
      return objectMapper.writeValueAsString(value);
    } catch (Exception e) {
      throw new IllegalStateException("Falha ao serializar resultado de ferramenta");
    }
  }

  private void finalizeQuietly(AiQuotaService.Reservation reservation, boolean success) {
    try {
      quotaService.finalizeStatus(reservation, success);
    } catch (RuntimeException e) {
      log.error("aiQuestionFinalizeFailed error={}", e.getClass().getSimpleName());
    }
  }

  private void logProviderFailure(
      UUID runId,
      String provider,
      String model,
      long startNanos,
      Throwable error) {
    log.warn(
        "aiProviderFailed runId={} kind=question provider={} model={} durationMs={} error={}",
        runId,
        provider,
        model,
        elapsedMs(startNanos),
        error == null ? "AI_PROVIDER_FAILED" : error.getClass().getSimpleName());
  }

  private static long elapsedMs(long startNanos) {
    return Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
  }

  private static ApiException mapContextFailure(AiContextException exception) {
    String code = exception.code();
    HttpStatus status =
        switch (code) {
          case "RUN_NOT_FOUND" -> HttpStatus.NOT_FOUND;
          default -> HttpStatus.BAD_REQUEST;
        };
    return new ApiException(status, code, "Parâmetro inválido");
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
}
