package com.flowforge.nodes;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.flowforge.connectors.Connectors;
import com.flowforge.graph.Expressions;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.*;

@Component
public class Registry {

  public record Result(JsonNode output, String route) {}

  public record Context(
    UUID owner,
    String type,
    JsonNode config,
    JsonNode input
  ) {}

  public interface NodeExecutor {
    Result execute(Context context) throws Exception;
  }

  private final Map<String, NodeExecutor> executors = new HashMap<>();

  public Registry(Connectors remote) {
    Catalog.types.forEach((name, def) ->
      executors.put(
        name,
        def.external() ? ctx -> ok(remote.invoke(ctx)) : this::local
      )
    );
  }

  static Result ok(JsonNode data) {
    return new Result(data, "success");
  }

  public Result run(
    UUID user,
    JsonNode node,
    JsonNode context,
    boolean simulation,
    JsonNode mocks
  ) throws Exception {
    String type = required(node, "type"),
      id = required(node, "id");
    JsonNode c = Expressions.resolve(node.path("config"), context);
    check(c.toString().length() < 262144, "Configuration too large");
    if (Catalog.types.get(type).external() && simulation) {
      check(mocks.has(id), "Missing mock for " + id);
      return ok(mocks.get(id));
    }
    return executors
      .get(type)
      .execute(new Context(user, type, c, context.path("input")));
  }

  public static boolean compare(JsonNode l, String op, JsonNode r) {
    check(l != null && !l.isMissingNode(), "Missing comparison field");
    return switch (op) {
      case "eq" -> l.equals(r);
      case "ne" -> !l.equals(r);
      case "contains" -> l.asText().contains(r.asText());
      case "exists" -> !l.isNull();
      case "gt", "lt", "gte", "lte" -> {
        check(l.isNumber() && r.isNumber(), "Expected numbers");
        int cmp = l.decimalValue().compareTo(r.decimalValue());
        yield switch (op) {
          case "gt" -> cmp > 0;
          case "lt" -> cmp < 0;
          case "gte" -> cmp >= 0;
          default -> cmp <= 0;
        };
      }
      default -> throw new IllegalArgumentException("Invalid operator");
    };
  }

  Result local(Context ctx) {
    var c = ctx.config;
    var input = ctx.input;
    String type = ctx.type;
    return switch (type) {
      case "IF", "FILTER", "VALIDATION" -> {
        boolean value = compare(
          c.path("left"),
          required(c, "operator"),
          c.path("right")
        );
        if (type.equals("VALIDATION")) check(value, "Validation failed");
        yield new Result(
          input,
          type.equals("IF")
            ? String.valueOf(value)
            : value
              ? "success"
              : "inactive"
        );
      }
      case "SWITCH" -> {
        String route = "default";
        for (var v : c.path("cases"))
          if (v.equals(c.path("value"))) route = v.asText();
        yield new Result(input, route);
      }
      case "SET_VARIABLE" -> ok(
        JSON.createObjectNode().set(required(c, "name"), c.path("value"))
      );
      case "TEXT_SPLIT" -> {
        var separator = c.path("separator").asText("");
        check(!separator.isEmpty(), "Missing separator");
        var parts = required(c, "text").split(
          java.util.regex.Pattern.quote(separator),
          5001
        );
        check(parts.length <= 5000, "Too many parts");
        yield ok(JSON.createObjectNode().set("items", JSON.valueToTree(parts)));
      }
      case "LIST_ITEM" -> {
        var items = c.path("items");
        var index = c.path("index");
        check(
          items.isArray() &&
            index.isIntegralNumber() &&
            index.canConvertToInt() &&
            index.intValue() >= 0 &&
            index.intValue() < items.size(),
          "Select an index within the list, starting at zero"
        );
        yield ok(
          JSON.createObjectNode().set("item", items.get(index.intValue()))
        );
      }
      case "TEXT_JOIN", "COUNT_ITEMS" -> {
        var items = c.path("items");
        check(items.isArray(), "Expected items array");
        if (type.equals("COUNT_ITEMS")) yield ok(
          JSON.createObjectNode().put("count", items.size())
        );
        String separator = c.path("separator").asText("");
        var out = new StringJoiner(separator);
        for (var item : items) {
          check(item.isValueNode(), "Join expects scalar values");
          out.add(item.asText());
          check(out.length() <= 65536, "Joined text too long");
        }
        yield ok(JSON.createObjectNode().put("text", out.toString()));
      }
      case "TEXT_REPLACE" -> {
        String text = required(c, "text"),
          find = required(c, "find"),
          replacement = c.path("replacement").asText("");
        long size = text.length();
        for (
          int i = 0;
          (i = text.indexOf(find, i)) >= 0;
          i += find.length()
        ) size += replacement.length() - find.length();
        check(size <= 65536, "Replacement text too long");
        yield ok(
          JSON.createObjectNode().put("text", text.replace(find, replacement))
        );
      }
      case "ROUND_NUMBER" -> {
        int places = c.path("places").asInt(-1);
        check(
          places >= 0 && places <= 10 && c.path("number").isNumber(),
          "Expected a number and 0 to 10 places"
        );
        var number = c.path("number").decimalValue();
        check(Math.abs((long) number.scale()) < 1000, "Number out of range");
        yield ok(
          JSON.createObjectNode().put(
            "number",
            number.setScale(places, java.math.RoundingMode.HALF_UP)
          )
        );
      }
      case "BASE64_ENCODE" -> ok(
        JSON.createObjectNode().put(
          "text",
          java.util.Base64.getEncoder().encodeToString(
            required(c, "text").getBytes(
              java.nio.charset.StandardCharsets.UTF_8
            )
          )
        )
      );
      case "JSON_PARSER" -> ok(json(required(c, "text")));
      case "JSON_MAPPER" -> ok(c.path("fields"));
      case "TEXT_FORMATTER" -> ok(
        JSON.createObjectNode().put("text", required(c, "text"))
      );
      case "DATE_FORMATTER" -> ok(
        JSON.createObjectNode().put(
          "date",
          LocalDate.parse(required(c, "date").substring(0, 10)).format(
            java.time.format.DateTimeFormatter.ofPattern(required(c, "pattern"))
          )
        )
      );
      case "ARRAY_FILTER", "REMOVE_DUPLICATES" -> {
        check(c.path("items").isArray(), "Expected items array");
        var items = JSON.createArrayNode();
        Set<JsonNode> seen = new HashSet<>();
        for (var item : c.get("items"))
          if (
            type.equals("ARRAY_FILTER")
              ? compare(
                  item.path(required(c, "key")),
                  required(c, "operator"),
                  c.path("right")
                )
              : seen.add(c.has("key") ? item.path(c.get("key").asText()) : item)
          ) items.add(item);
        yield ok(JSON.createObjectNode().set("items", items));
      }
      case "STOP" -> new Result(input, "stop");
      case
        "MERGE",
        "LOG",
        "DELAY",
        "SPLIT",
        "ERROR_HANDLER",
        "MANUAL_TRIGGER",
        "WEBHOOK_TRIGGER",
        "SCHEDULED_TRIGGER" -> ok(input);
      default -> throw new IllegalArgumentException("Unsupported node");
    };
  }
}
