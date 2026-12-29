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
    return build(
      r.category(),
      r.types().split(","),
      r.links(),
      r.mode() == Mode.CONNECTED
    );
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
    String trigger = connected
      ? null
      : builder.add("MANUAL_TRIGGER", Composer.obj(), null, null);
    for (String step : steps) {
      String t = type(step);
      if (!connected && (!standalone(t) || actions.contains(t))) continue;
      if (!t.endsWith("_TRIGGER")) actions.add(t);
      String id = builder.add(
        t,
        config(t),
        connected ? null : trigger,
        "success"
      );
      if (connected) {
        id = t.endsWith("_TRIGGER") ? "trigger" : "step" + ids.size();
        ((ObjectNode) builder.nodes.get(ids.size())).put("id", id);
      }
      ids.add(id);
    }
    if (connected) for (String link : links.split(",")) {
      String[] fields = link.split(":");
      int a = Integer.parseInt(fields[0]),
        port = Integer.parseInt(fields[1]),
        b = Integer.parseInt(fields[2]);
      boolean conditional = type(steps[a]).equals("IF");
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
      category + " · " + String.join(" + ", actions).replace('_', ' ');
    builder.graph.put("name", title.substring(0, Math.min(95, title.length())));
    Workflows.safe(builder.graph);
    new Plan(builder.graph);
    return new Preview(
      builder.graph,
      (connected
        ? "Original main connections with sample settings. "
        : "Only the listed actions are included, once each, as independent manual branches. Original triggers, conditions and links are excluded. ") +
        "Use Test with sample data. Configure fields, destinations and credentials before publishing."
    );
  }
}
