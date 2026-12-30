package com.flowforge.ai;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import com.flowforge.graph.Plan;
import com.flowforge.workflow.Workflows;
import java.util.*;
import java.util.regex.Pattern;

// Exact changes preserve unrelated settings, including both sides of a decision.
final class DraftRevision {

  private static final Pattern LIMIT = Pattern.compile(
    "(?i)(?:please )?(?:change|set|raise|lower|update) (?:the )?(?:threshold|limit)(?: from -?\\d+(?:\\.\\d+)?)? to (-?\\d+(?:\\.\\d+)?)[.!]?"
  );
  private static final Pattern CHANNEL = Pattern.compile(
    "(?i)(?:replace|switch|change) (slack|discord) (?:with|to) (slack|discord)[.!]?"
  );
  private static final Pattern TIME = Pattern.compile(
    "(?i)(?:run|schedule)(?: it| this)? (daily|every day|every weekday|weekdays|every morning) at (\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)?)(?: (utc|ist))?[.!]?"
  );
  private static final Pattern APPEND = Pattern.compile(
    "(?i)(?:then |also )?(?:add |append |send (?:a )?(?:notification|message) to |notify )?(slack|discord|log|logging|a log)(?: (?:on|to) (?:the )?(true|false)(?: branch| path)?)?[.!]?"
  );

  static ObjectNode edit(ObjectNode original, String change) {
    var g = original.deepCopy();
    var plan = new Plan(g);
    var limit = LIMIT.matcher(change);
    var channel = CHANNEL.matcher(change);
    var time = TIME.matcher(change);
    var append = APPEND.matcher(change);
    if (limit.matches()) {
      var choices = plan.nodes
        .values()
        .stream()
        .filter(
          n ->
            Set.of("IF", "FILTER", "VALIDATION").contains(Plan.type(n)) &&
            n.at("/config/right").isNumber()
        )
        .toList();
      check(
        choices.size() == 1,
        "Choose a draft with one numeric condition or edit the original prompt to specify the field."
      );
      ((ObjectNode) choices.getFirst().get("config")).put(
        "right",
        new java.math.BigDecimal(limit.group(1))
      );
    } else if (channel.matches()) {
      String from = channel.group(1).toUpperCase(Locale.ROOT) + "_WEBHOOK";
      var hits = plan.nodes
        .values()
        .stream()
        .filter(n -> Plan.type(n).equals(from))
        .toList();
      check(
        hits.size() == 1,
        "Specify a single notification to replace in the original prompt."
      );
      ((ObjectNode) hits.getFirst()).put(
        "type",
        channel.group(2).toUpperCase(Locale.ROOT) + "_WEBHOOK"
      );
    } else if (time.matches()) {
      var n = (ObjectNode) plan.nodes.get(plan.trigger);
      check(
        !Plan.type(n).equals("WEBHOOK_TRIGGER"),
        "A webhook supplies event data. Change the original prompt to specify a scheduled data source."
      );
      String zone = n.at("/config/zone").asText("UTC");
      if (time.group(3) != null) zone = time.group(3).equalsIgnoreCase("IST")
        ? "Asia/Kolkata"
        : "UTC";
      n.put("type", "SCHEDULED_TRIGGER")
        .putObject("config")
        .put("cron", Composer.cron(change.toLowerCase(Locale.ROOT)))
        .put("zone", zone)
        .put("misfire", "SKIP");
    } else if (append.matches()) {
      String source,
        route = "success";
      if (append.group(2) != null) {
        var branches = plan.order
          .stream()
          .filter(id -> Plan.type(plan.nodes.get(id)).equals("IF"))
          .toList();
        check(
          branches.size() == 1,
          "Choose a draft with a single decision to edit a true or false path."
        );
        source = branches.getFirst();
        route = append.group(2).toLowerCase(Locale.ROOT);
      } else {
        var leaves = plan.order
          .stream()
          .filter(id -> plan.outgoing.get(id).isEmpty())
          .toList();
        check(
          leaves.size() == 1 &&
            !Plan.type(plan.nodes.get(leaves.getFirst())).equals("IF") &&
            !Plan.type(plan.nodes.get(leaves.getFirst())).equals("SWITCH"),
          "Which path should receive this action? Try “Add Slack on the true branch”."
        );
        source = leaves.getFirst();
      }
      String type = switch (append.group(1).toLowerCase(Locale.ROOT)) {
        case "slack" -> "SLACK_WEBHOOK";
        case "discord" -> "DISCORD_WEBHOOK";
        default -> "LOG";
      };
      String id = "step" + plan.nodes.size();
      while (plan.nodes.containsKey(id)) id += "a";
      var step = ((ArrayNode) g.get("nodes"))
        .addObject()
        .put("id", id)
        .put("type", type);
      var cfg = step.putObject("config");
      if (!type.equals("LOG")) cfg.put("text", "Workflow update: {{input}}");
      ((ArrayNode) g.get("edges"))
        .addObject()
        .put("id", "add_" + id)
        .put("source", source)
        .put("target", id)
        .put("sourceHandle", route);
    } else return null;
    check(!original.equals(g), "The draft already has that setting.");
    Workflows.safe(g);
    new Plan(g);
    return g;
  }

  static String compact(ObjectNode graph, JsonNode sample) {
    var plan = new Plan(graph);
    var prior = JSON.createObjectNode().put("name", required(graph, "name"));
    prior.set("sample", sample);
    var steps = prior.putArray("steps");
    var ids = new ArrayList<String>();
    for (String id : plan.order) {
      var node = plan.nodes.get(id);
      check(
        LocalModel.supports(Plan.type(node)) &&
          plan.incoming.get(id).size() <= 1,
        "Edit this workflow in the visual editor."
      );
      var step = steps.addObject().put("type", Plan.type(node));
      step.set("config", node.path("config"));
      if (!id.equals(plan.trigger)) {
        var e = plan.incoming.get(id).getFirst();
        step
          .put("from", ids.indexOf(required(e, "source")))
          .put("route", Plan.route(e));
      }
      ids.add(id);
    }
    check(
      prior.toString().length() < 4800,
      "This draft is too large to revise with the local model."
    );
    return prior.toString();
  }
}
