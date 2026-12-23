package com.mirante.ai;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Porta do provedor OpenAI-compatible; fake em testes e implementação HTTP real. */
public interface AiProviderClient {

  AiCompletion complete(AiCompletionRequest request, Duration timeout);

  record AiCompletionRequest(
      String model,
      List<Message> messages,
      int maxOutputTokens,
      List<ToolDefinition> tools,
      boolean jsonObject) {
    public AiCompletionRequest {
      messages = messages == null ? List.of() : List.copyOf(messages);
      tools = tools == null ? List.of() : List.copyOf(tools);
    }

    public AiCompletionRequest(String model, List<Message> messages, int maxOutputTokens) {
      this(model, messages, maxOutputTokens, List.of(), true);
    }

    public record Message(
        String role, String content, List<ToolCall> toolCalls, String toolCallId) {
      public Message {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
      }

      public Message(String role, String content) {
        this(role, content, List.of(), null);
      }
    }

    public record ToolDefinition(
        String name, String description, Map<String, Object> parameters) {}
  }

  record ToolCall(String id, String name, String argumentsJson) {}

  record AiCompletion(
      String content,
      List<ToolCall> toolCalls,
      Integer promptTokens,
      Integer completionTokens,
      Integer totalTokens) {
    public AiCompletion {
      toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    public AiCompletion(
        String content, Integer promptTokens, Integer completionTokens, Integer totalTokens) {
      this(content, List.of(), promptTokens, completionTokens, totalTokens);
    }
  }
}
