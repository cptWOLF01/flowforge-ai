package com.flowforge.ai;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import com.flowforge.graph.Plan;
import com.flowforge.nodes.Catalog;
import com.flowforge.workflow.Workflows;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
final class LocalModel {

  record Result(ObjectNode graph, JsonNode sample) {}

  private final boolean enabled;
  private final String instructions;
  private final JsonNode schema;
  private final Semaphore slot = new Semaphore(1);
  private final HttpClient client = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(3))
    .followRedirects(HttpClient.Redirect.NEVER)
    .version(HttpClient.Version.HTTP_1_1)
    .build();
  private static final String BASE = "http://local-model:8080";
  private static final Set<String> ALLOWED = Set.of(
    "MANUAL_TRIGGER",
    "WEBHOOK_TRIGGER",
    "SCHEDULED_TRIGGER",
    "TEXT_SPLIT",
    "TEXT_JOIN",
    "TEXT_REPLACE",
    "COUNT_ITEMS",
    "ROUND_NUMBER",
    "BASE64_ENCODE",
    "JSON_MAPPER",
    "TEXT_FORMATTER",
    "DATE_FORMATTER",
    "JSON_PARSER",
    "ARRAY_FILTER",
    "REMOVE_DUPLICATES",
    "IF",
    "FILTER",
    "VALIDATION",
    "HTTP_REQUEST",
    "SMTP_EMAIL",
    "SLACK_WEBHOOK",
    "DISCORD_WEBHOOK",
    "DELAY",
    "LOG",
    "STOP"
  );

  LocalModel(
    @Value("${FORGE_LOCAL_AI:false}") boolean enabled
  ) throws IOException {
    this.enabled = enabled;
    try (var in = getClass().getResourceAsStream("/planner-schema.json")) {
      schema = JSON.readTree(Objects.requireNonNull(in));
    }
    try (var in = getClass().getResourceAsStream("/local-planner.txt")) {
      instructions = new String(
        Objects.requireNonNull(in).readAllBytes(),
        StandardCharsets.UTF_8
      );
    }
  }

  boolean ready() {
    if (!enabled) return false;
    try {
      return (
        client
          .send(
            HttpRequest.newBuilder(URI.create(BASE + "/health"))
              .timeout(Duration.ofSeconds(3))
              .GET()
              .build(),
            HttpResponse.BodyHandlers.discarding()
          )
          .statusCode() == 200
      );
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    } catch (IOException e) {
      return false;
    }
  }

  static boolean supports(String type) {
    return ALLOWED.contains(type);
  }

  Result generate(String prompt) {
    return generate(prompt, "", "");
  }

  Result generate(String prompt, String previous, String change) {
    check(enabled, "Local Qwen is not enabled on this server.");
    check(slot.tryAcquire(), "The local model is busy. Try again shortly.");
    try {
      long deadline = System.nanoTime() + Duration.ofSeconds(105).toNanos();
      String task = change.isBlank()
        ? prompt
        : "Original request: " +
          prompt +
          "\nExisting inactive workflow: " +
          previous +
          "\nRequested change: " +
          change +
          "\nReturn the complete updated plan. Preserve all unrelated steps, routes and sample fields. The latest change overrides the original request.";
      String correction = "";
      for (int attempt = 0; attempt < 2; attempt++) {
        var body = JSON.createObjectNode()
          .put("model", "qwen-local")
          .put("temperature", 0)
          .put("max_tokens", 1000);
        body
          .putObject("response_format")
          .put("type", "json_object")
          .set("schema", schema);
        var messages = body.putArray("messages");
        messages
          .addObject()
          .put("role", "system")
          .put(
            "content",
            plannerInstructions(
              change.isBlank() ? prompt : prompt + " " + change
            )
          );
        messages
          .addObject()
          .put("role", "user")
          .put("content", task + correction);
        var request = HttpRequest.newBuilder(
          URI.create(BASE + "/v1/chat/completions")
        )
          .timeout(Duration.ofNanos(Math.max(1, deadline - System.nanoTime())))
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
          .build();
        var response = client.send(
          request,
          HttpResponse.BodyHandlers.ofString()
        );
        check(
          response.statusCode() == 200,
          "Local inference failed. Check model availability or shorten the prompt."
        );
        var choice = json(response.body()).at("/choices/0");
        check(
          "stop".equals(choice.path("finish_reason").asText()),
          "The draft was too long. Split your request into fewer steps."
        );
        JsonNode result;
        try {
          result = JSON.reader()
            .with(
              com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION
            )
            .with(
              com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS
            )
            .readTree(required(choice.path("message"), "content"));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
          throw new IllegalArgumentException(
            "Invalid plan from the local model. Try simpler steps."
          );
        }
        if (result.has("question")) return compile(result, prompt);
        try {
          var compiled = compile(
            result,
            prompt + "\n" + change,
            change.isBlank() ? prompt : change
          );
          checkIntent(compiled.graph(), prompt + " " + change);
          DraftCheck.verify(compiled.graph(), compiled.sample());
          return compiled;
        } catch (IllegalArgumentException invalid) {
          if (
            attempt > 0 ||
            deadline - System.nanoTime() < Duration.ofSeconds(20).toNanos()
          ) throw invalid;
          String reason = String.valueOf(invalid.getMessage());
          correction =
            "\nYour previous plan failed validation. " +
            (reason.startsWith("Sample failed at")
              ? reason
              : "Check configuration keys, upstream fields and branch indexes.") +
            " Generate a corrected plan from scratch with matching sample data. If information is missing ask one question.";
        }
      }
      throw new IllegalStateException("No validated draft");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalArgumentException("Local generation interrupted.");
    } catch (IOException e) {
      throw new IllegalArgumentException(
        "Local model unavailable or timed out. Try again or choose pattern-assisted drafts."
      );
    } finally {
      slot.release();
    }
  }

  // Preserve the boundary the user specified when a single explicit field
  // comparison is unambiguous. Never guess across multiple comparisons.
  private static final java.util.regex.Pattern LIMIT =
    java.util.regex.Pattern.compile(
      "(?i)\\b([\\w.-]+)\\s+(?:is\\s+)?(strictly above|above|over|exceeds|greater than or equal to|greater than|more than|at least|no less than|below|under|less than or equal to|less than|at most|no more than|>=|<=|>|<)\\s*(-?\\d+(?:\\.\\d+)?)(?![\\w]|[.,]\\d)"
    );

  private static void preserveLimit(ObjectNode config, String prompt) {
    var match = LIMIT.matcher(prompt);
    if (!match.find()) return;
    var field = match.group(1);
    var phrase = match.group(2).toLowerCase(Locale.ROOT);
    var number = new java.math.BigDecimal(match.group(3));
    if (
      match.find() ||
      !config
        .path("left")
        .asText()
        .toLowerCase(Locale.ROOT)
        .endsWith("." + field.toLowerCase(Locale.ROOT) + "}}")
    ) return;
    var op = switch (phrase) {
      case
        "at least",
        "no less than",
        "greater than or equal to",
        ">=" -> "gte";
      case "at most", "no more than", "less than or equal to", "<=" -> "lte";
      case "below", "under", "less than", "<" -> "lt";
      default -> "gt";
    };
    config.put("operator", op).put("right", number);
  }

  private String plannerInstructions(String prompt) {
    String base = instructions;
    if (
      !prompt
        .toLowerCase(Locale.ROOT)
        .matches(
          "(?s).*\\b(split|join|combine|replace|count|round|rounding|base64|encode|separator|delimiter)\\b.*"
        )
    ) base = base.replaceAll(
      "(?m)^(?:TEXT_SPLIT|TEXT_REPLACE|COUNT_ITEMS) [^\\r\\n]*\\R",
      ""
    );
    String lower = prompt.toLowerCase(Locale.ROOT);
    if (lower.contains("duplicate") || lower.contains("unique")) base =
      base.replace(
        "REMOVE_DUPLICATES {\"items\":\"{{input.items}}\",\"key\":\"id\"} returns items.",
        "REMOVE_DUPLICATES {\"items\":\"{{input.items}}\"} returns items. For plain strings never set key. For unique counts use REMOVE_DUPLICATES before COUNT_ITEMS. Each step consumes the previous step's items."
      );
    return base + Patterns.routingHint(prompt);
  }

  static void checkIntent(ObjectNode graph, String request) {
    String p = request.toLowerCase(Locale.ROOT);
    for (var node : graph.path("nodes")) {
      String type = Plan.type(node);
      if (
        type.equals("REMOVE_DUPLICATES") &&
        p.contains("split") &&
        !p.contains(" by ") &&
        !p.contains(" key ")
      ) ((ObjectNode) node.get("config")).remove("key");
      if (type.equals("SMTP_EMAIL")) check(
        p.matches("(?s).*\\b(e-?mails?|mail|gmail|smtp|receipt)\\b.*"),
        "Confirm whether the workflow should send an email."
      );
      if (type.equals("SLACK_WEBHOOK") || type.equals("DISCORD_WEBHOOK")) check(
        p.contains(type.split("_")[0].toLowerCase(Locale.ROOT)),
        "Name the delivery channel in your prompt."
      );
    }
    if (p.matches("(?s).*\\b(otherwise|else)\\b.*")) {
      boolean alternative = false;
      for (var edge : graph.path("edges"))
        if (Plan.route(edge).equals("false")) alternative = true;
      check(alternative, "Specify separate actions for both outcomes.");
    }
    if (p.contains("unique items") || p.contains("remove duplicates")) check(
      graph
        .path("nodes")
        .findValuesAsText("type")
        .contains("REMOVE_DUPLICATES"),
      "Specify how to remove duplicates."
    );
  }

  static void preserveSeparator(ObjectNode config, String prompt) {
    var match = java.util.regex.Pattern.compile(
      "(?i)\\b(?:at|on|by|using|with)\\s+(?:(?:every|each|the|a)\\s+)?(commas?|semicolons?|pipes?|tabs?|newlines?)\\b"
    ).matcher(prompt);
    if (!match.find()) return;
    String word = match.group(1).toLowerCase(Locale.ROOT);
    if (match.find()) return;
    config.put(
      "separator",
      switch (word) {
        case "comma", "commas" -> ",";
        case "semicolon", "semicolons" -> ";";
        case "pipe", "pipes" -> "|";
        case "tab", "tabs" -> "\t";
        default -> "\n";
      }
    );
  }

  static Result compile(JsonNode plan, String prompt) {
    return compile(plan, prompt, prompt);
  }

  private static Result compile(
    JsonNode plan,
    String prompt,
    String instruction
  ) {
    Workflows.safe(plan);
    if (plan.has("question")) throw new IllegalArgumentException(
      "Qwen asks: " +
        required(plan, "question").substring(
          0,
          Math.min(280, plan.path("question").asText().length())
        )
    );
    var steps = plan.path("steps");
    var sample = plan.path("sample");
    check(
      sample.isObject() && sample.toString().length() < 8192,
      "Ask for a small sample input object."
    );
    check(
      steps.isArray() && steps.size() >= 2 && steps.size() <= 12,
      "Specify one trigger and 1–11 actions."
    );
    var name = required(plan, "name");
    check(name.length() <= 100, "Use a shorter workflow name.");
    var graph = JSON.createObjectNode()
      .put("schemaVersion", 1)
      .put("name", name);
    var nodes = graph.putArray("nodes");
    var edges = graph.putArray("edges");
    for (int i = 0; i < steps.size(); i++) {
      var step = steps.get(i);
      String type = required(step, "type");
      check(
        ALLOWED.contains(type) && type.endsWith("_TRIGGER") == (i == 0),
        "Unsupported action or trigger position. Rephrase your request."
      );
      JsonNode config = step.path("config");
      check(config.isObject(), "Each action requires configuration.");
      if (
        type.equals("TEXT_SPLIT") &&
        steps
          .findValuesAsText("type")
          .stream()
          .filter("TEXT_SPLIT"::equals)
          .count() == 1
      ) preserveSeparator((ObjectNode) config, instruction);
      if (Set.of("IF", "FILTER", "VALIDATION").contains(type)) preserveLimit(
        (ObjectNode) config,
        instruction
      );
      var defaults = Catalog.types.get(type).defaults();
      config
        .fieldNames()
        .forEachRemaining(k ->
          check(
            defaults.has(k) ||
              (type.equals("REMOVE_DUPLICATES") && k.equals("key")),
            "Unexpected setting for " + type + ". Review your request."
          )
        );
      if (type.equals("HTTP_REQUEST")) {
        String address = required(config, "url");
        var uri = staticAddress(address);
        check(
          "GET".equals(required(config, "method")) &&
            "https".equals(uri.getScheme()) &&
            uri.getHost() != null &&
            uri.getUserInfo() == null &&
            uri.getRawQuery() == null &&
            uri.getFragment() == null &&
            prompt.contains(address),
          "Provide the exact HTTPS GET address without credentials or query parameters."
        );
      }
      if (type.equals("SMTP_EMAIL")) {
        var to = required(config, "to");
        check(
          to.matches("\\{\\{(?:trigger|input)\\.[a-zA-Z0-9_-]+}}") ||
            (to.matches("[^\\s,;@]+@[^\\s,;@]+") && prompt.contains(to)),
          "Supply the recipient address or a trigger email field."
        );
      }
      if (type.equals("JSON_MAPPER")) check(
        config.path("fields").isObject() && !config.get("fields").isEmpty(),
        "Specify which fields to map."
      );
      String id = i == 0 ? "trigger" : "step" + i;
      var node = nodes.addObject().put("id", id).put("type", type);
      node.set("config", config);
      node
        .putObject("position")
        .put("x", 60 + i * 310)
        .put("y", 100);
      if (i == 0) continue;
      check(
        !step.has("from") || step.get("from").isInt(),
        "Invalid step reference."
      );
      int from = step.path("from").asInt(i - 1);
      String route = step.path("route").asText("success");
      // A model may redundantly annotate the condition itself with its
      // outgoing port. Only the two child steps control branch selection.
      if (
        type.equals("IF") &&
        from == i &&
        Set.of("true", "false").contains(route) &&
        !steps
          .get(i - 1)
          .path("type")
          .asText()
          .equals("IF")
      ) {
        from = i - 1;
        route = "success";
      }
      check(from >= 0 && from < i, "Steps may reference only earlier steps.");
      // These producers return a single list. Bind absent inputs to the actual parent.
      String sourceType = steps.get(from).path("type").asText();
      if (
        Set.of("REMOVE_DUPLICATES", "COUNT_ITEMS", "TEXT_JOIN").contains(
          type
        ) &&
        Set.of("TEXT_SPLIT", "REMOVE_DUPLICATES", "ARRAY_FILTER").contains(
          sourceType
        ) &&
        config.path("items").asText("").isBlank() &&
        !config.path("items").isContainerNode()
      ) ((ObjectNode) config).put("items", "{{input.items}}");
      check(
        steps.get(from).path("type").asText().equals("IF")
          ? Set.of("true", "false").contains(route)
          : route.equals("success"),
        "Specify true and false branches explicitly."
      );
      edges
        .addObject()
        .put("id", "to_" + id)
        .put("source", nodes.get(from).get("id").asText())
        .put("target", id)
        .put("sourceHandle", route);
    }
    var checked = new Plan(graph);
    for (var entry : checked.nodes.entrySet())
      if (Plan.type(entry.getValue()).equals("IF")) check(
        checked.outgoing
          .get(entry.getKey())
          .stream()
          .anyMatch(edge -> Plan.route(edge).equals("true")),
        "Specify what to do when the condition is true."
      );
    return new Result(graph, sample);
  }
}
