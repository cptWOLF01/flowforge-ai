package com.flowforge.ai;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.node.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

/** Compose new, review-only DAGs from supported clauses without executing imported code. */
final class Composer {

  static final Pattern CONDITION = Pattern.compile(
    "(?i)\\b(?:if|when|whenever|where)\\s+(?:the\\s+)?(?:numeric\\s+)?(?:field\\s+)?([a-z][a-z0-9_.]{0,63})(?:\\s+|(?=[<>=]))(?:is\\s+)?(greater than or equal to|less than or equal to|greater than|more than|over|above|exceeds|less than|below|under|at least|at most|equals|is\\b|contains|>=|<=|==|=|>|<)\\s*['\"]?(-?\\d+(?:\\.\\d+)?|[a-z][a-z0-9_-]*)"
  );
  static final Pattern DELAY = Pattern.compile(
    "(?i)\\b(?:delay|wait)(?: for)? (\\d{1,5}) (seconds?|minutes?|hours?)\\b"
  );
  static final Pattern CLOCK = Pattern.compile(
    "(?i)\\bat (\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?\\b"
  );
  static final Pattern URL = Pattern.compile("https://[^\\s,<>\"']+");
  static final Pattern ACTION = Pattern.compile(
    "(?i)\\b(slack|discord|e-?mail|log|summari[sz]e|classify|remove duplicates|deduplicate|wait|delay|parse json|split (?:the )?(?:incoming )?text|count (?:the )?(?:unique )?items)\\b"
  );
  final ObjectNode graph = JSON.createObjectNode().put("schemaVersion", 1);
  final ArrayNode nodes = graph.putArray("nodes"),
    edges = graph.putArray("edges");
  final List<String> names = new ArrayList<>();

  String add(String type, ObjectNode config, String parent, String route) {
    String id = parent == null ? "trigger" : "step" + nodes.size();
    var n = nodes.addObject().put("id", id).put("type", type);
    n.set("config", config);
    n.putObject("position")
      .put("x", nodes.size() * 310)
      .put("y", 120);
    if (parent != null) edges
      .addObject()
      .put("id", "to_" + id)
      .put("source", parent)
      .put("target", id)
      .put("sourceHandle", route);
    return id;
  }

  static ObjectNode obj() {
    return JSON.createObjectNode();
  }

  static String cron(String p) {
    var interval = Pattern.compile("every (\\d{1,3}) minutes?").matcher(p);
    if (interval.find()) {
      int n = Integer.parseInt(interval.group(1));
      check(
        n > 0 && n <= 59 && 60 % n == 0,
        "Choose a minute interval that divides an hour"
      );
      return "0 0/" + n + " * * * ?";
    }
    if (p.contains("hourly") || p.contains("every hour")) return "0 0 * * * ?";
    var clock = CLOCK.matcher(p);
    int hour = 9,
      minute = 0;
    if (clock.find()) {
      hour = Integer.parseInt(clock.group(1));
      if (clock.group(2) != null) minute = Integer.parseInt(clock.group(2));
      if (clock.group(3) != null) {
        check(hour >= 1 && hour <= 12, "Use a 12-hour time with AM or PM");
        hour = (hour % 12) + (clock.group(3).equalsIgnoreCase("pm") ? 12 : 0);
      }
      check(hour < 24 && minute < 60, "Check the scheduled time");
    }
    return (
      "0 " +
      minute +
      " " +
      hour +
      (p.contains("weekday") ? " ? * MON-FRI" : " * * ?")
    );
  }

  ObjectNode build(String prompt) {
    if (!prompt.matches("(?is).*(remove duplicates|deduplicate).*")) {
      prompt = prompt.replaceAll(
        "(?i)\\bcount (?:the )?unique items\\b",
        "remove duplicates then count items"
      );
    }
    String p = prompt.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    boolean scheduled = p.matches(
      ".*\\b(daily|hourly|every (hour|morning|day|weekday|\\d+ minutes?)|weekdays?)\\b.*"
    );
    check(
      !(scheduled && p.contains("webhook")),
      "Choose a schedule or an incoming webhook as the trigger."
    );
    String from = add(
      scheduled
        ? "SCHEDULED_TRIGGER"
        : p.contains("webhook")
          ? "WEBHOOK_TRIGGER"
          : "MANUAL_TRIGGER",
      scheduled
        ? obj()
            .put("cron", cron(p))
            .put(
              "zone",
              p.contains("ist") &&
                Pattern.compile("\\bist\\b").matcher(p).find()
                ? "Asia/Kolkata"
                : "UTC"
            )
            .put("misfire", "SKIP")
        : obj(),
      null,
      null
    );
    var url = URL.matcher(prompt);
    boolean explicit = url.find();
    if (
      explicit || Pattern.compile("\\b(fetch|api|http)\\b").matcher(p).find()
    ) {
      String address = explicit
        ? url.group().replaceFirst("[.)]+$", "")
        : "http://mock:8080/jobs";
      check(
        !explicit ||
          (!url.find() &&
            !address.contains("@") &&
            !address.contains("?") &&
            !address.contains("#")),
        "Supply one HTTPS address without credentials or query parameters"
      );
      check(
        !Pattern.compile("\\b(post|put|delete|patch)\\b").matcher(p).find(),
        "Specify write actions in the editor. Local API drafts use GET."
      );
      from = add(
        "HTTP_REQUEST",
        obj().put("method", "GET").put("url", address),
        from,
        "success"
      );
      names.add("API read");
    }
    var condition = CONDITION.matcher(prompt);
    String clean = URL.matcher(prompt).replaceAll(" ");
    if (condition.find()) {
      String key = condition.group(1),
        value = condition.group(3);
      String op = switch (condition.group(2).toLowerCase(Locale.ROOT)) {
        case
          "greater than",
          "more than",
          "above",
          "over",
          "exceeds",
          ">" -> "gt";
        case "less than", "below", "under", "<" -> "lt";
        case "greater than or equal to", "at least", ">=" -> "gte";
        case "less than or equal to", "at most", "<=" -> "lte";
        case "contains" -> "contains";
        default -> "eq";
      };
      String source = from.equals("trigger") ? "trigger." : from + ".body.";
      if (key.startsWith("trigger.") || key.startsWith("input.")) source = "";
      var cfg = obj()
        .put("left", "{{" + source + key + "}}")
        .put("operator", op);
      if (value.matches("-?\\d+(\\.\\d+)?")) cfg.put(
        "right",
        new BigDecimal(value)
      );
      else if (value.matches("true|false")) cfg.put(
        "right",
        Boolean.parseBoolean(value)
      );
      else cfg.put("right", value);
      String prefix = URL.matcher(
        prompt.substring(0, condition.start())
      ).replaceAll(" ");
      from = actions(prefix, from, "success");
      String branch = add("IF", cfg, from, "success");
      names.add(key + " check");
      String[] parts = prompt
        .substring(condition.end())
        .split("(?i)\\b(?:otherwise|else)\\b", 2);
      check(
        !actions(parts[0], branch, "true").equals(branch),
        "Specify an action after the condition"
      );
      if (parts.length == 2) check(
        !actions(parts[1], branch, "false").equals(branch),
        "Specify the alternative action"
      );
    } else {
      check(
        !p.matches(".*\\b(if|otherwise|else|unless)\\b.*"),
        "Describe one condition such as 'if amount exceeds 100 then email, otherwise log'."
      );
      actions(clean, from, "success");
    }
    check(
      nodes.size() > 1,
      "Describe a trigger and at least one supported action."
    );
    String name = String.join(" · ", names);
    graph.put("name", name.substring(0, Math.min(85, name.length())));
    return graph;
  }

  String actions(String clause, String parent, String route) {
    var m = ACTION.matcher(clause);
    String last = parent;
    int end = 0;
    boolean previousNotification = false;
    while (m.find()) {
      check(nodes.size() < 30, "Split the request into smaller workflows");
      var c = obj();
      String word = m.group().toLowerCase(Locale.ROOT);
      if (word.startsWith("split ")) word = "split text";
      if (word.startsWith("count ")) word = "count items";
      String type = switch (word) {
        case "split text" -> {
          c.put("text", "{{trigger.text}}");
          LocalModel.preserveSeparator(c, clause);
          check(
            c.has("separator"),
            "Specify a separator, for example split text on commas."
          );
          yield "TEXT_SPLIT";
        }
        case "count items" -> {
          c.put(
            "items",
            last.equals("trigger") ? "{{trigger.items}}" : "{{input.items}}"
          );
          yield "COUNT_ITEMS";
        }
        case "slack", "discord" -> {
          c.put("text", "Workflow update: {{input}}");
          yield word.toUpperCase(Locale.ROOT) + "_WEBHOOK";
        }
        case "email", "e-mail" -> {
          c.put("to", "demo@example.org")
            .put("subject", "Workflow update")
            .put("text", "Update: {{input}}");
          yield "SMTP_EMAIL";
        }
        case "wait", "delay" -> {
          var delay = DELAY.matcher(clause.substring(m.start()));
          check(
            delay.lookingAt(),
            "Specify the delay in seconds, minutes or hours"
          );
          int scale = delay.group(2).startsWith("hour")
            ? 3600
            : delay.group(2).startsWith("minute")
              ? 60
              : 1;
          c.put("seconds", scale * Integer.parseInt(delay.group(1)));
          yield "DELAY";
        }
        case "parse json" -> {
          c.put("text", "{{trigger.text}}");
          yield "JSON_PARSER";
        }
        case "remove duplicates", "deduplicate" -> {
          c.put("items", "{{input.items}}");
          yield "REMOVE_DUPLICATES";
        }
        case "summarize", "summarise", "classify" -> {
          c.put("model", "gpt-4o-mini").put("prompt", "{{input}}");
          yield word.equals("classify") ? "CLASSIFICATION" : "SUMMARISATION";
        }
        default -> "LOG";
      };
      boolean notification = Set.of(
        "SMTP_EMAIL",
        "DISCORD_WEBHOOK",
        "SLACK_WEBHOOK"
      ).contains(type);
      boolean fanout =
        previousNotification &&
        notification &&
        clause
          .substring(end, m.start())
          .matches("(?is).*\\b(and|parallel)\\b.*") &&
        !last.equals(parent);
      if (!fanout && end > 0) {
        parent = last;
        route = "success";
      }
      last = add(type, c, parent, route);
      previousNotification = notification;
      names.add(word);
      end = m.end();
    }
    return last;
  }
}
