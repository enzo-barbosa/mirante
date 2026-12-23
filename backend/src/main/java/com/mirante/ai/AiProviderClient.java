package com.mirante.ai;

import java.time.Duration;
import java.util.List;

/** Porta do provedor OpenAI-compatible; fake em testes e implementação HTTP real. */
public interface AiProviderClient {

  AiCompletion complete(AiCompletionRequest request, Duration timeout);

  record AiCompletionRequest(String model, List<Message> messages, int maxOutputTokens) {
    public AiCompletionRequest {
      messages = messages == null ? List.of() : List.copyOf(messages);
    }

    public record Message(String role, String content) {}
  }

  record AiCompletion(
      String content, Integer promptTokens, Integer completionTokens, Integer totalTokens) {}
}
