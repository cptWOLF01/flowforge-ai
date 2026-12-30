package com.flowforge.ai;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.node.*;
import com.flowforge.graph.Plan;
import com.flowforge.nodes.Catalog;
import com.flowforge.workflow.Workflows;
import java.util.*;

// Only application-owned configurations can cross the catalog boundary.
final class PatternDraft {

  enum Mode {
    CONNECTED,
    PARTIAL,
    REFERENCE,
  }

  record Preview(ObjectNode draft, String warning) {}

  static String type(String raw) {
    return switch (raw.toLowerCase(Locale.ROOT)) {
      case "manualtrigger", "start" -> "MANUAL_TRIGGER";
      case "webhook", "webhooktrigger" -> "WEBHOOK_TRIGGER";
      case "scheduletrigger", "crontrigger", "cron" -> "SCHEDULED_TRIGGER";
      case "httprequest", "downloadurl" -> "HTTP_REQUEST";
      case
        "emailsend",
        "sendemail",
        "gmail",
        "microsoftoutlook" -> "SMTP_EMAIL";
      case "slack" -> "SLACK_WEBHOOK";
      case "discord" -> "DISCORD_WEBHOOK";
      case "if" -> "IF";
      case "filter" -> "FILTER";
      case "wait", "delay" -> "DELAY";
      case "merge" -> "MERGE";
      case "set", "setvalueforkey" -> "JSON_MAPPER";
      case "removeduplicates" -> "REMOVE_DUPLICATES";
      case "datetime", "formatdate" -> "DATE_FORMATTER";
      case "textsplit" -> "TEXT_SPLIT";
      case "textcombine" -> "TEXT_JOIN";
      case "textreplace" -> "TEXT_REPLACE";
      case "count" -> "COUNT_ITEMS";
      case "round" -> "ROUND_NUMBER";
      case "base64encode" -> "BASE64_ENCODE";
      case "text", "showresult" -> "TEXT_FORMATTER";
      case "summarize", "summarizationchain" -> "SUMMARISATION";
      case "textclassifier" -> "CLASSIFICATION";
      case "noop" -> "LOG";
      default -> "";
    };
  }

  static boolean standalone(String t) {
    return (
      !t.isEmpty() &&
      !t.endsWith("_TRIGGER") &&
      !Set.of("LOG", "IF", "MERGE", "DELAY").contains(t)
    );
  }

  static Mode classify(String types, String links) {
    var steps = types.split(",");
    boolean complete = !links.isEmpty() && steps.length <= 50,
      useful = false;
    int triggers = 0;
    for (String step : steps) {
      String t = type(step);
      if (t.isEmpty()) complete = false;
      if (t.endsWith("_TRIGGER")) triggers++;
      useful |= standalone(t);
    }
    if (complete && triggers == 1) {
      try {
        build("Sample", steps, links, true);
        return Mode.CONNECTED;
      } catch (IllegalArgumentException invalid) {
        /* Cycles and disconnected nodes cannot run as a plan. */
      }
    }
    return useful ? Mode.PARTIAL : Mode.REFERENCE;
  }

  static ObjectNode config(String t) {
    ObjectNode c = Catalog.types.get(t).defaults().deepCopy();
    switch (t) {
      case "HTTP_REQUEST" -> c.put("url", "http://mock:8080/jobs");
      case "SMTP_EMAIL" -> c.put("to", "demo@example.org")
        .put("subject", "Workflow update")
        .put("text", "Update: {{input}}");
      case "SLACK_WEBHOOK", "DISCORD_WEBHOOK" -> c.put(
        "text",
        "Update: {{input}}"
      );
      case "TEXT_FORMATTER" -> c.put("text", "Result: {{input}}");
      case "REMOVE_DUPLICATES" -> c.put("items", "{{trigger.items}}");
      case "DATE_FORMATTER" -> c.put("pattern", "dd/MM/yyyy");
    }
    return c;
  }

  static Preview preview(Patterns.PatternRow r) {
    check(
      r.mode() != Mode.REFERENCE,
      "No compatible action. Choose another pattern."
    );
    if (r.mode() == Mode.PARTIAL && !r.links().isEmpty()) {
      var prefix = prefix(r.category(), r.types().split(","), r.links());
      if (prefix != null) return prefix;
    }
    return build(
      r.category(),
      r.types().split(","),
      r.links(),
      r.mode() == Mode.CONNECTED
    );
  }

  // Retain only the reachable prefix. Missing inputs, loops and unsupported
  // ports block downstream steps, including writes behind an omitted gate.
  static Preview prefix(String category, String[] raw, String links) {
    var types = Arrays.stream(raw).map(PatternDraft::type).toList();
    var keep = new LinkedHashMap<Integer, Integer>();
    int[] pending = new int[raw.length];
    var edges = new ArrayList<int[]>();
    for (String link : links.split(",")) {
      int[] e = Arrays.stream(link.split(":"))
        .mapToInt(Integer::parseInt)
        .toArray();
      pending[e[2]]++;
      if (e[1] == 0 || (e[1] == 1 && types.get(e[0]).equals("IF"))) edges.add(
        e
      );
    }
    var queue = new ArrayDeque<Integer>();
    for (int i = 0; i < raw.length; i++) if (
      pending[i] == 0 && types.get(i).endsWith("_TRIGGER")
    ) queue.add(i);
    if (queue.size() != 1) return null;
    while (!queue.isEmpty() && keep.size() < 50) {
      int a = queue.remove();
      keep.put(a, keep.size());
      for (var e : edges)
        if (e[0] == a && --pending[e[2]] == 0) {
          String t = types.get(e[2]);
          if (!t.isEmpty() && !t.endsWith("_TRIGGER")) queue.add(e[2]);
        }
    }
    if (
      keep
        .keySet()
        .stream()
        .noneMatch(i -> standalone(types.get(i)))
    ) return null;
    var paths = new StringJoiner(",");
    for (var e : edges)
      if (keep.containsKey(e[0]) && keep.containsKey(e[2])) paths.add(
        keep.get(e[0]) + ":" + e[1] + ":" + keep.get(e[2])
      );
    String[] kept = keep
      .keySet()
      .stream()
      .map(i -> raw[i])
      .toArray(String[]::new);
    var draft = build(category, kept, paths.toString(), true).draft();
    return new Preview(
      draft,
      "Partial workflow · " +
        kept.length +
        " of " +
        raw.length +
        " steps. Recorded connections retained up to unsupported steps. Review sample settings and test before publishing."
    );
  }

  static String output(String type) {
    return switch (type) {
      case "TEXT_SPLIT", "REMOVE_DUPLICATES" -> "items";
      case "TEXT_JOIN", "TEXT_REPLACE" -> "text";
      case "ROUND_NUMBER" -> "number";
      default -> "";
    };
  }

  static String input(String type) {
    return switch (type) {
      case "TEXT_JOIN", "REMOVE_DUPLICATES", "COUNT_ITEMS" -> "items";
      case "TEXT_SPLIT", "TEXT_REPLACE", "BASE64_ENCODE" -> "text";
      case "ROUND_NUMBER" -> "number";
      default -> "";
    };
  }

  static Preview build(
    String category,
    String[] steps,
    String links,
    boolean connected
  ) {
    var builder = new Composer();
    var ids = new ArrayList<String>();
    var actions = new LinkedHashSet<String>();
    var producers = new HashMap<String, String>();
    int inferred = 0;
    String trigger = connected
      ? null
      : builder.add("MANUAL_TRIGGER", Composer.obj(), null, null);
    for (String step : steps) {
      String t = type(step);
      if (!connected && (!standalone(t) || actions.contains(t))) continue;
      if (!t.endsWith("_TRIGGER")) actions.add(t);
      var settings = config(t);
      String field = input(t);
      String parent = connected ? null : producers.getOrDefault(field, trigger);
      if (!connected && !parent.equals(trigger)) {
        settings.put(field, "{{input." + field + "}}");
        inferred++;
      }
      String id = builder.add(t, settings, parent, "success");
      if (!output(t).isEmpty()) producers.put(output(t), id);
      if (connected) {
        id = t.endsWith("_TRIGGER") ? "trigger" : "step" + ids.size();
        ((ObjectNode) builder.nodes.get(ids.size())).put("id", id);
      }
      ids.add(id);
    }
    if (!connected && inferred == 0) return new StarterFlow().compile(
      steps,
      actions
    );
    if (connected) for (String link : links.split(",")) {
      String[] fields = link.split(":");
      int a = Integer.parseInt(fields[0]),
        port = Integer.parseInt(fields[1]),
        b = Integer.parseInt(fields[2]);
      boolean conditional = type(steps[a]).equals("IF");
      String field = input(type(steps[b]));
      if (
        !field.isEmpty() &&
        field.equals(output(type(steps[a]))) &&
        Arrays.stream(links.split(","))
          .filter(linkText -> linkText.endsWith(":" + b))
          .count() == 1
      ) ((ObjectNode) builder.nodes.get(b).get("config")).put(
        field,
        "{{input." + field + "}}"
      );
      check(port == 0 || (conditional && port == 1), "Unsupported output");
      builder.edges
        .addObject()
        .put("id", "edge" + builder.edges.size())
        .put("source", ids.get(a))
        .put("target", ids.get(b))
        .put(
          "sourceHandle",
          conditional ? (port == 0 ? "true" : "false") : "success"
        );
    }
    String title =
      (connected ? category + " · " : "") +
      String.join(
        " + ",
        actions.stream().limit(3).map(PatternDraft::displayName).toList()
      ) +
      (actions.size() > 3 ? " + " + (actions.size() - 3) + " more" : "");
    builder.graph.put("name", title.substring(0, Math.min(95, title.length())));
    Workflows.safe(builder.graph);
    new Plan(builder.graph);
    return new Preview(
      builder.graph,
      (connected
        ? "Original main connections with sample settings. "
        : "Partial starter · " +
          inferred +
          (inferred == 1
            ? " suggested data link. "
            : " suggested data links. ") +
          "Other actions use manual input. Original conditions and connections are excluded. ") +
        "Use Test with sample data. Configure fields, destinations and credentials before publishing."
    );
  }

  static String displayName(String t) {
    return switch (t) {
      case "TEXT_SPLIT" -> "Split text";
      case "LIST_ITEM" -> "Select item";
      case "TEXT_JOIN" -> "Join items";
      case "TEXT_REPLACE" -> "Replace text";
      case "HTTP_REQUEST" -> "HTTP request";
      case "BASE64_ENCODE" -> "Encode Base64";
      case "SMTP_EMAIL" -> "Send email";
      case "JSON_MAPPER" -> "Map fields";
      case "DATE_FORMATTER" -> "Format date";
      case "SLACK_WEBHOOK" -> "Notify Slack";
      case "DISCORD_WEBHOOK" -> "Notify Discord";
      default -> t.charAt(0) +
        t.substring(1).toLowerCase(Locale.ROOT).replace('_', ' ');
    };
  }
}
