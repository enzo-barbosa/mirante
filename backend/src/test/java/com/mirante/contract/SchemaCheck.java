package com.mirante.contract;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Validador mínimo de JSON Schema 2020-12 para os contratos model/facts no backend. */
public final class SchemaCheck {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final JsonNode rootSchema;

  private SchemaCheck(JsonNode rootSchema) {
    this.rootSchema = rootSchema;
  }

  public static SchemaCheck model() {
    return load(Path.of("..", "contracts", "schemas", "model", "v0", "model.schema.json"));
  }

  public static SchemaCheck facts() {
    return load(Path.of("..", "contracts", "schemas", "facts", "v0", "facts.schema.json"));
  }

  public static SchemaCheck explanation() {
    return load(Path.of("..", "contracts", "schemas", "ai", "v0", "explanation.schema.json"));
  }

  private static SchemaCheck load(Path path) {
    try {
      return new SchemaCheck(MAPPER.readTree(Files.readString(path)));
    } catch (IOException e) {
      throw new IllegalStateException("schema não encontrado: " + path, e);
    }
  }

  public static JsonNode readJson(String json) {
    return MAPPER.readTree(json);
  }

  public List<String> validate(JsonNode instance) {
    List<String> errors = new ArrayList<>();
    validateNode(instance, rootSchema, "$", errors);
    return errors;
  }

  private void validateNode(JsonNode instance, JsonNode schema, String path, List<String> errors) {
    if (schema == null || !schema.isObject()) return;
    if (schema.has("$ref")) {
      JsonNode referenced = resolveRef(schema.get("$ref").asText());
      if (referenced == null) {
        errors.add(path + ": $ref não resolvido");
        return;
      }
      validateNode(instance, referenced, path, errors);
    }
    if (schema.has("type") && !matchesType(instance, schema.get("type"))) {
      errors.add(path + ": tipo esperado " + schema.get("type") + ", recebido " + instance);
      return;
    }
    if (schema.has("const") && !instance.equals(schema.get("const"))) {
      errors.add(path + ": const esperado " + schema.get("const"));
    }
    if (schema.has("enum")) {
      boolean found = false;
      for (JsonNode allowed : schema.get("enum")) {
        if (instance.equals(allowed)) {
          found = true;
          break;
        }
      }
      if (!found) errors.add(path + ": valor fora do enum: " + instance);
    }
    if (instance.isString()) {
      String value = instance.asString();
      if (schema.has("minLength") && value.length() < schema.get("minLength").asInt()) {
        errors.add(path + ": string menor que minLength");
      }
      if (schema.has("maxLength") && value.length() > schema.get("maxLength").asInt()) {
        errors.add(path + ": string maior que maxLength");
      }
      if (schema.has("pattern")
          && !Pattern.compile(schema.get("pattern").asString()).matcher(value).find()) {
        errors.add(path + ": string não casa com pattern");
      }
    }
    if (instance.isIntegralNumber()
        && schema.has("minimum")
        && instance.asLong() < schema.get("minimum").asLong()) {
      errors.add(path + ": inteiro menor que minimum");
    }
    if (instance.isObject()) validateObject(instance, schema, path, errors);
    if (instance.isArray()) {
      if (schema.has("minItems") && instance.size() < schema.get("minItems").asInt()) {
        errors.add(path + ": array menor que minItems");
      }
      if (schema.has("maxItems") && instance.size() > schema.get("maxItems").asInt()) {
        errors.add(path + ": array maior que maxItems");
      }
      if (schema.has("uniqueItems") && schema.get("uniqueItems").asBoolean()) {
        for (int i = 0; i < instance.size(); i++) {
          for (int j = i + 1; j < instance.size(); j++) {
            if (instance.get(i).equals(instance.get(j))) {
              errors.add(path + ": array com itens duplicados");
            }
          }
        }
      }
      if (schema.has("items")) {
        for (int i = 0; i < instance.size(); i++) {
          validateNode(instance.get(i), schema.get("items"), path + "[" + i + "]", errors);
        }
      }
    }
    if (schema.has("allOf")) {
      for (JsonNode subSchema : schema.get("allOf")) {
        validateNode(instance, subSchema, path, errors);
      }
    }
    if (schema.has("if")) {
      List<String> ifErrors = new ArrayList<>();
      validateNode(instance, schema.get("if"), path, ifErrors);
      if (ifErrors.isEmpty() && schema.has("then")) {
        validateNode(instance, schema.get("then"), path, errors);
      } else if (!ifErrors.isEmpty() && schema.has("else")) {
        validateNode(instance, schema.get("else"), path, errors);
      }
    }
  }

  private void validateObject(JsonNode instance, JsonNode schema, String path, List<String> errors) {
    if (schema.has("required")) {
      for (JsonNode required : schema.get("required")) {
        if (!instance.has(required.asString())) {
          errors.add(path + ": campo obrigatório ausente " + required.asString());
        }
      }
    }
    JsonNode properties = schema.get("properties");
    if (properties != null && properties.isObject()) {
      for (Map.Entry<String, JsonNode> property : properties.properties()) {
        if (instance.has(property.getKey())) {
          validateNode(
              instance.get(property.getKey()),
              property.getValue(),
              path + "." + property.getKey(),
              errors);
        }
      }
    }
    if (schema.has("additionalProperties")) {
      JsonNode additional = schema.get("additionalProperties");
      for (String field : instance.propertyNames()) {
        boolean defined = properties != null && properties.has(field);
        if (defined) continue;
        if (additional.isBoolean() && !additional.asBoolean()) {
          errors.add(path + ": propriedade adicional não permitida " + field);
        } else if (additional.isObject()) {
          validateNode(instance.get(field), additional, path + "." + field, errors);
        }
      }
    }
  }

  private boolean matchesType(JsonNode instance, JsonNode typeNode) {
    if (typeNode.isArray()) {
      for (JsonNode candidate : typeNode) {
        if (matchesType(instance, candidate)) return true;
      }
      return false;
    }
    return switch (typeNode.asString()) {
      case "object" -> instance.isObject();
      case "array" -> instance.isArray();
      case "string" -> instance.isString();
      case "integer" -> instance.isIntegralNumber();
      case "number" -> instance.isNumber();
      case "boolean" -> instance.isBoolean();
      case "null" -> instance.isNull();
      default -> false;
    };
  }

  private JsonNode resolveRef(String ref) {
    if (!ref.startsWith("#/")) return null;
    JsonNode current = rootSchema;
    for (String segment : ref.substring(2).split("/")) {
      current = current.get(segment.replace("~1", "/").replace("~0", "~"));
      if (current == null) return null;
    }
    return current;
  }
}
