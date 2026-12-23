package com.mirante.ai;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Cliente HTTP mínimo OpenAI-compatible (POST /chat/completions), sem SDK nem redirects. */
@Component
public class OpenAiCompatibleClient implements AiProviderClient {

  static final int MAX_RESPONSE_BYTES = 1024 * 1024;
  private static final Duration MAX_CONNECT_TIMEOUT = Duration.ofSeconds(5);

  private final AiProperties properties;
  private final ObjectMapper objectMapper;
  private final HttpClient client;

  public OpenAiCompatibleClient(AiProperties properties, ObjectMapper objectMapper) {
    properties.validate();
    this.properties = properties;
    this.objectMapper = objectMapper;
    Duration connectTimeout =
        properties.getTimeout().compareTo(MAX_CONNECT_TIMEOUT) < 0
            ? properties.getTimeout()
            : MAX_CONNECT_TIMEOUT;
    this.client =
        HttpClient.newBuilder()
            .connectTimeout(connectTimeout)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
  }

  @Override
  public AiCompletion complete(AiCompletionRequest request, Duration timeout) {
    if (request == null
        || request.model() == null
        || request.model().isBlank()
        || request.messages().isEmpty()
        || request.maxOutputTokens() <= 0) {
      throw new AiProviderException("Requisição de IA inválida");
    }
    if (timeout == null || timeout.isZero() || timeout.isNegative()) {
      throw new AiProviderException("Tempo limite do provedor esgotado");
    }
    if (properties.getBaseUrl() == null || properties.getBaseUrl().isBlank()) {
      throw new AiProviderException("Provedor de IA não configurado");
    }
    String payload;
    try {
      payload = objectMapper.writeValueAsString(payload(request));
    } catch (Exception e) {
      throw new AiProviderException("Falha ao serializar requisição de IA");
    }
    URI endpoint;
    try {
      endpoint = URI.create(endpointUrl());
    } catch (IllegalArgumentException e) {
      throw new AiProviderException("Endpoint de IA inválido");
    }
    HttpRequest httpRequest =
        HttpRequest.newBuilder(endpoint)
            .timeout(timeout)
            .header("Authorization", "Bearer " + properties.getApiKey())
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
            .build();
    HttpResponse<InputStream> response;
    try {
      response = client.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AiProviderException("Requisição de IA interrompida");
    } catch (IOException e) {
      throw new AiProviderException("Falha de comunicação com o provedor de IA");
    }
    try (InputStream bodyStream = response.body()) {
      if (response.statusCode() < 200 || response.statusCode() > 299) {
        throw new AiProviderException("Provedor de IA retornou erro");
      }
      byte[] body = readLimited(bodyStream);
      String text = decodeUtf8Strict(body);
      return parseResponse(text);
    } catch (IOException e) {
      throw new AiProviderException("Falha ao ler resposta do provedor de IA");
    }
  }

  private Map<String, Object> payload(AiCompletionRequest request) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("model", request.model());
    List<Map<String, Object>> messages = new ArrayList<>();
    for (AiCompletionRequest.Message message : request.messages()) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("role", message.role());
      if (message.content() != null) item.put("content", message.content());
      if (!message.toolCalls().isEmpty()) {
        List<Map<String, Object>> calls = new ArrayList<>();
        for (ToolCall call : message.toolCalls()) {
          Map<String, Object> fn = new LinkedHashMap<>();
          fn.put("name", call.name());
          fn.put("arguments", call.argumentsJson());
          Map<String, Object> encoded = new LinkedHashMap<>();
          encoded.put("id", call.id());
          encoded.put("type", "function");
          encoded.put("function", fn);
          calls.add(encoded);
        }
        item.put("tool_calls", calls);
      }
      if (message.toolCallId() != null) item.put("tool_call_id", message.toolCallId());
      messages.add(item);
    }
    body.put("messages", messages);
    body.put("max_tokens", request.maxOutputTokens());
    body.put("stream", false);
    if (!request.tools().isEmpty()) {
      List<Map<String, Object>> tools = new ArrayList<>();
      for (AiCompletionRequest.ToolDefinition tool : request.tools()) {
        Map<String, Object> fn = new LinkedHashMap<>();
        fn.put("name", tool.name());
        fn.put("description", tool.description());
        fn.put("parameters", tool.parameters());
        Map<String, Object> encoded = new LinkedHashMap<>();
        encoded.put("type", "function");
        encoded.put("function", fn);
        tools.add(encoded);
      }
      body.put("tools", tools);
      body.put("tool_choice", "auto");
    } else if (request.jsonObject()) {
      body.put("response_format", Map.of("type", "json_object"));
    }
    return body;
  }

  private String endpointUrl() {
    String base = properties.getBaseUrl().trim();
    while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
    return base + "/chat/completions";
  }

  private AiCompletion parseResponse(String text) {
    JsonNode root;
    try {
      root = objectMapper.readTree(text);
    } catch (Exception e) {
      throw new AiProviderException("Resposta do provedor de IA inválida");
    }
    if (root == null || !root.isObject()) {
      throw new AiProviderException("Resposta do provedor de IA inválida");
    }
    JsonNode choices = root.get("choices");
    if (choices == null || !choices.isArray() || choices.isEmpty()) {
      throw new AiProviderException("Resposta do provedor de IA sem escolhas");
    }
    JsonNode message = choices.get(0).get("message");
    if (message == null || !message.isObject()) {
      throw new AiProviderException("Resposta do provedor de IA sem mensagem");
    }
    JsonNode contentNode = message.get("content");
    String content = null;
    if (contentNode != null && !contentNode.isNull()) {
      if (!contentNode.isString()) {
        throw new AiProviderException("Resposta do provedor de IA inválida");
      }
      content = contentNode.asString();
    }
    List<ToolCall> toolCalls = toolCalls(message);
    if (toolCalls.isEmpty() && (content == null || content.isBlank())) {
      throw new AiProviderException("Resposta do provedor de IA sem conteúdo");
    }
    Integer promptTokens = token(root, "prompt_tokens");
    Integer completionTokens = token(root, "completion_tokens");
    Integer totalTokens = token(root, "total_tokens");
    if (totalTokens == null && promptTokens != null && completionTokens != null) {
      totalTokens = saturatedSum(promptTokens, completionTokens);
    }
    return new AiCompletion(content, toolCalls, promptTokens, completionTokens, totalTokens);
  }

  private static List<ToolCall> toolCalls(JsonNode message) {
    JsonNode node = message.get("tool_calls");
    if (node == null || node.isNull()) return List.of();
    if (!node.isArray() || node.size() > 8) {
      throw new AiProviderException("Resposta do provedor de IA inválida");
    }
    List<ToolCall> calls = new ArrayList<>();
    for (JsonNode item : node) {
      if (!item.isObject()) throw new AiProviderException("Resposta do provedor de IA inválida");
      JsonNode idNode = item.get("id");
      JsonNode function = item.get("function");
      if (idNode == null
          || !idNode.isString()
          || idNode.asString().isBlank()
          || idNode.asString().length() > 128
          || function == null
          || !function.isObject()) {
        throw new AiProviderException("Resposta do provedor de IA inválida");
      }
      JsonNode nameNode = function.get("name");
      JsonNode argumentsNode = function.get("arguments");
      if (nameNode == null
          || !nameNode.isString()
          || nameNode.asString().isBlank()
          || nameNode.asString().length() > 64
          || argumentsNode == null
          || !argumentsNode.isString()) {
        throw new AiProviderException("Resposta do provedor de IA inválida");
      }
      calls.add(
          new ToolCall(idNode.asString(), nameNode.asString(), argumentsNode.asString()));
    }
    return List.copyOf(calls);
  }

  private static Integer token(JsonNode root, String field) {
    JsonNode usage = root.get("usage");
    if (usage == null || !usage.isObject()) return null;
    JsonNode value = usage.get(field);
    if (value == null || !value.isIntegralNumber()) return null;
    long number = value.asLong();
    if (number < 0 || number > Integer.MAX_VALUE) return null;
    return (int) number;
  }

  private static Integer saturatedSum(int left, int right) {
    long sum = (long) left + right;
    return sum > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) sum;
  }

  private static byte[] readLimited(InputStream in) throws IOException {
    byte[] bytes = in.readNBytes(MAX_RESPONSE_BYTES + 1);
    if (bytes.length > MAX_RESPONSE_BYTES) {
      throw new AiProviderException("Resposta do provedor de IA acima do limite");
    }
    return bytes;
  }

  private static String decodeUtf8Strict(byte[] bytes) {
    CharsetDecoder decoder =
        StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
    try {
      return decoder.decode(ByteBuffer.wrap(bytes)).toString();
    } catch (CharacterCodingException e) {
      throw new AiProviderException("Resposta do provedor de IA inválida");
    }
  }
}
