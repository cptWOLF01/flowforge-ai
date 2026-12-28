package com.flowforge.graph;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import java.util.regex.*;

public class Expressions {

  static final Pattern TOKEN = Pattern.compile("\\{\\{\\s*([^{}]+?)\\s*}}");

  public static JsonNode resolve(JsonNode value, JsonNode context) {
    return expand(value, context, new int[] { 262144 });
  }

  private static JsonNode expand(
    JsonNode value,
    JsonNode context,
    int[] budget
  ) {
    if (value.isObject()) {
      var out = JSON.createObjectNode();
      value
        .fields()
        .forEachRemaining(e ->
          out.set(e.getKey(), expand(e.getValue(), context, budget))
        );
      return out;
    }
    if (value.isArray()) {
      var out = JSON.createArrayNode();
      value.forEach(v -> out.add(expand(v, context, budget)));
      return out;
    }
    if (!value.isTextual()) return value;
    Matcher m = TOKEN.matcher(value.textValue());
    if (m.matches()) {
      var resolved = read(m.group(1), context);
      check(
        (budget[0] -= resolved.toString().length()) >= 0,
        "Expression output too large"
      );
      return resolved;
    }
    return TextNode.valueOf(
      m.replaceAll(r -> {
        var v = read(r.group(1), context);
        check(
          (budget[0] -= v.toString().length()) >= 0,
          "Expression output too large"
        );
        return Matcher.quoteReplacement(
          v.isContainerNode() ? v.toString() : v.asText()
        );
      })
    );
  }

  static JsonNode read(String expr, JsonNode context) {
    String[] pieces = expr.split("\\s*\\|\\s*");
    String path = pieces[0];
    check(
      path.length() <= 256 &&
        path.matches("[\\w-]+(?:\\.[\\w-]+|\\[\\d{1,6}])*"),
      "Invalid path"
    );
    JsonNode v = context;
    for (String key : path.replace("[", ".").replace("]", "").split("\\."))
      v =
        v.isArray() && key.matches("\\d{1,6}")
          ? v.path(Integer.parseInt(key))
          : v.path(key);
    for (int i = 1; i < pieces.length; i++) {
      String op = pieces[i];
      if (op.startsWith("default:")) {
        if (v.isMissingNode() || v.isNull()) v = json(op.substring(8));
        continue;
      }
      check(!v.isMissingNode(), "Missing field " + path);
      v = switch (op) {
        case "upper" -> TextNode.valueOf(v.asText().toUpperCase(Locale.ROOT));
        case "lower" -> TextNode.valueOf(v.asText().toLowerCase(Locale.ROOT));
        case "trim" -> TextNode.valueOf(v.asText().trim());
        case "string" -> TextNode.valueOf(
          v.isContainerNode() ? v.toString() : v.asText()
        );
        case "number" -> DecimalNode.valueOf(
          new java.math.BigDecimal(v.asText())
        );
        case "boolean" -> {
          check(
            Set.of("true", "false").contains(v.asText()),
            "Invalid boolean"
          );
          yield BooleanNode.valueOf(Boolean.parseBoolean(v.asText()));
        }
        default -> throw new IllegalArgumentException(
          "Unknown expression operation"
        );
      };
    }
    check(!v.isMissingNode(), "Missing field " + path);
    return v;
  }

  static void validate(JsonNode value, Set<String> available) {
    if (value.isContainerNode()) {
      value.forEach(v -> validate(v, available));
      return;
    }
    if (!value.isTextual()) return;
    var m = TOKEN.matcher(value.asText());
    while (m.find()) {
      String[] parts = m.group(1).split("\\|");
      for (int i = 1; i < parts.length; i++) {
        String op = parts[i].trim();
        if (op.startsWith("default:")) check(
          json(op.substring(8)) != null,
          "Expected default JSON value"
        );
        else check(
          Set.of(
            "upper",
            "lower",
            "trim",
            "number",
            "boolean",
            "string"
          ).contains(op),
          "Invalid operation"
        );
      }
      String path = parts[0].trim();
      check(
        path.length() <= 256 &&
          path.matches("[\\w-]+(?:\\.[\\w-]+|\\[\\d{1,6}])*") &&
          available.contains(path.split("[.\\[]")[0]),
        "Invalid upstream reference " + path
      );
    }
    check(!m.replaceAll("").contains("{{"), "Malformed expression");
  }
}
