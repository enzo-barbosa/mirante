package com.mirante.worker.java;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Validador mínimo de JSON Schema 2020-12 para o subconjunto usado em contracts/schemas. */
final class SchemaValidator {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final JsonNode rootSchema;

  private SchemaValidator(JsonNode rootSchema) {
    this.rootSchema = rootSchema;
  }

  static SchemaValidator facts() {
    Path schemaPath =
        Path.of("..", "..", "contracts", "schemas", "facts", "v0", "facts.schema.json");
    try {
      return new SchemaValidator(MAPPER.readTree(Files.readString(schemaPath)));
    } catch (IOException e) {
      throw new IllegalStateException("Não foi possível ler o schema de fatos: " + schemaPath, e);
    }
  }

  List<String> validate(JsonNode instance) {
    List<String> errors = new ArrayList<>();
    validateNode(instance, rootSchema, "$", errors);
    return List.copyOf(errors);
  }

  private void validateNode(JsonNode instance, JsonNode schema, String path, List<String> errors) {
    if (schema == null || !schema.isObject()) return;
    if (schema.has("$ref")) {
      JsonNode referenced = resolveRef(schema.get("$ref").asText());
      if (referenced == null) {
        errors.add(path + ": $ref não resolvido " + schema.get("$ref").asText());
        return;
      }
      validateNode(instance, referenced, path, errors);
    }
    if (schema.has("type") && !matchesType(instance, schema.get("type"))) {
      errors.add(path + ": tipo esperado " + schema.get("type") + ", recebido " + instance);
      return;
    }
    if (schema.has("const") && !instance.equals(schema.get("const"))) {
      errors.add(path + ": const esperado " + schema.get("const") + ", recebido " + instance);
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
    if (instance.isTextual()) {
      String value = instance.asText();
      if (schema.has("minLength") && value.length() < schema.get("minLength").asInt()) {
        errors.add(path + ": string menor que minLength");
      }
      if (schema.has("maxLength") && value.length() > schema.get("maxLength").asInt()) {
        errors.add(path + ": string maior que maxLength");
      }
      if (schema.has("pattern")
          && !Pattern.compile(schema.get("pattern").asText()).matcher(value).find()) {
        errors.add(path + ": string não casa com pattern " + schema.get("pattern").asText());
      }
    }
    if (instance.isIntegralNumber()
        && schema.has("minimum")
        && instance.asLong() < schema.get("minimum").asLong()) {
      errors.add(path + ": inteiro menor que minimum");
    }
    if (instance.isObject()) {
      validateObject(instance, schema, path, errors);
    }
    if (instance.isArray()) {
      if (schema.has("minItems") && instance.size() < schema.get("minItems").asInt()) {
        errors.add(path + ": array menor que minItems");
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
        if (!instance.has(required.asText())) {
          errors.add(path + ": campo obrigatório ausente " + required.asText());
        }
      }
    }
    JsonNode properties = schema.get("properties");
    if (properties != null && properties.isObject()) {
      for (Map.Entry<String, JsonNode> property : toIterable(properties)) {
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
      for (Iterator<String> it = instance.fieldNames(); it.hasNext(); ) {
        String field = it.next();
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

  private Iterable<Map.Entry<String, JsonNode>> toIterable(JsonNode object) {
    List<Map.Entry<String, JsonNode>> entries = new ArrayList<>();
    for (Iterator<Map.Entry<String, JsonNode>> it = object.fields(); it.hasNext(); ) {
      entries.add(it.next());
    }
    return entries;
  }

  private boolean matchesType(JsonNode instance, JsonNode typeNode) {
    if (typeNode.isArray()) {
      for (JsonNode candidate : typeNode) {
        if (matchesType(instance, candidate)) return true;
      }
      return false;
    }
    String type = typeNode.asText();
    return switch (type) {
      case "object" -> instance.isObject();
      case "array" -> instance.isArray();
      case "string" -> instance.isTextual();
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
