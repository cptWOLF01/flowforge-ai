package com.flowforge.ai;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.node.*;
import com.flowforge.graph.Plan;
import com.flowforge.workflow.Workflows;
import java.util.*;

// Local adaptations for action lists without a usable source path.
// Only native operation names and application-owned expressions enter the graph.
final class StarterFlow {

  private final Composer graph = new Composer();
  private final Map<String, String> results = new LinkedHashMap<>();
  private final Set<String> leaves = new LinkedHashSet<>();
  private final List<String> titles = new ArrayList<>();
  private String root = "trigger";

  private String add(
    String id,
    String type,
    ObjectNode cfg,
    String... parents
  ) {
    var n = graph.nodes.addObject().put("id", id).put("type", type);
    n.set("config", cfg);
    n.putObject("position")
      .put("x", graph.nodes.size() * 300)
      .put("y", 100);
    for (String parent : parents) {
      graph.edges
        .addObject()
        .put("id", "link" + graph.edges.size())
        .put("source", parent)
        .put("target", id)
        .put("sourceHandle", "success");
      leaves.remove(parent);
    }
    leaves.add(id);
    return id;
  }

  private String action(
    String id,
    String type,
    ObjectNode cfg,
    String parent,
    String field
  ) {
    add(id, type, cfg, parent);
    results.put(id, "{{" + id + (field.isEmpty() ? "" : "." + field) + "}}");
    titles.add(PatternDraft.displayName(type));
    return id;
  }

  private ObjectNode fields(Map<String, String> values) {
    var cfg = Composer.obj();
    var fields = cfg.putObject("fields");
    values.forEach(fields::put);
    return cfg;
  }

  PatternDraft.Preview compile(String[] raw, Set<String> actions) {
    add(root, "MANUAL_TRIGGER", Composer.obj());
    boolean pick = Arrays.stream(raw).anyMatch(
      s ->
        s.equalsIgnoreCase("choosefromlist") ||
        s.equalsIgnoreCase("getitemfromlist")
    );
    boolean delivery = actions
      .stream()
      .anyMatch(t -> t.endsWith("_WEBHOOK") || t.equals("SMTP_EMAIL"));
    if (delivery) root = add(
      "confirmDelivery",
      "VALIDATION",
      Composer.obj()
        .put("left", "{{trigger.confirmDelivery}}")
        .put("operator", "eq")
        .put("right", true),
      root
    );
    if (actions.contains("FILTER")) root = add(
      "eligible",
      "FILTER",
      PatternDraft.config("FILTER"),
      root
    );

    String items = null,
      text = null;
    if (actions.contains("HTTP_REQUEST")) {
      String request = action(
        "fetch",
        "HTTP_REQUEST",
        PatternDraft.config("HTTP_REQUEST"),
        root,
        "body"
      );
      if (
        !actions.contains("TEXT_SPLIT") &&
        (actions.contains("COUNT_ITEMS") ||
          pick ||
          actions.contains("REMOVE_DUPLICATES"))
      ) {
        items = add(
          "responseItems",
          "JSON_MAPPER",
          fields(Map.of("items", "{{input.body.items}}")),
          request
        );
        results.put(request, "{{fetch.statusCode}}");
      }
    }
    if (actions.contains("TEXT_REPLACE")) text = action(
      "replaced",
      "TEXT_REPLACE",
      PatternDraft.config("TEXT_REPLACE"),
      root,
      "text"
    );
    if (actions.contains("TEXT_SPLIT")) {
      var cfg = PatternDraft.config("TEXT_SPLIT");
      if (text != null) cfg.put("text", "{{input.text}}");
      items = action(
        "parts",
        "TEXT_SPLIT",
        cfg,
        text == null ? root : text,
        "items"
      );
    }
    if (actions.contains("REMOVE_DUPLICATES")) {
      var cfg = PatternDraft.config("REMOVE_DUPLICATES");
      if (items != null) cfg.put("items", "{{input.items}}");
      items = action(
        "unique",
        "REMOVE_DUPLICATES",
        cfg,
        items == null ? root : items,
        "items"
      );
    }
    if (pick) action(
      "selected",
      "LIST_ITEM",
      Composer.obj()
        .put("items", items == null ? "{{trigger.items}}" : "{{input.items}}")
        .put("index", "{{trigger.index}}"),
      items == null ? root : items,
      "item"
    );
    if (actions.contains("COUNT_ITEMS")) {
      var cfg = PatternDraft.config("COUNT_ITEMS");
      if (items != null) cfg.put("items", "{{input.items}}");
      action(
        "count",
        "COUNT_ITEMS",
        cfg,
        items == null ? root : items,
        "count"
      );
    }
    if (actions.contains("TEXT_JOIN")) {
      var cfg = PatternDraft.config("TEXT_JOIN");
      boolean link =
        items != null &&
        (!results.containsKey("fetch") || actions.contains("TEXT_SPLIT"));
      if (link) cfg.put("items", "{{input.items}}");
      text = action("joined", "TEXT_JOIN", cfg, link ? items : root, "text");
    }
    if (actions.contains("BASE64_ENCODE")) {
      var cfg = PatternDraft.config("BASE64_ENCODE");
      if (text != null) cfg.put("text", "{{input.text}}");
      action(
        "encoded",
        "BASE64_ENCODE",
        cfg,
        text == null ? root : text,
        "text"
      );
    }
    if (actions.contains("ROUND_NUMBER")) action(
      "rounded",
      "ROUND_NUMBER",
      PatternDraft.config("ROUND_NUMBER"),
      root,
      "number"
    );
    if (actions.contains("DATE_FORMATTER")) action(
      "formattedDate",
      "DATE_FORMATTER",
      PatternDraft.config("DATE_FORMATTER"),
      root,
      "date"
    );
    if (actions.contains("JSON_MAPPER")) action(
      "mapped",
      "JSON_MAPPER",
      fields(Map.of("result", "{{trigger.value}}")),
      root,
      "result"
    );
    for (String type : List.of("CLASSIFICATION", "SUMMARISATION"))
      if (actions.contains(type)) action(
        type.equals("CLASSIFICATION") ? "classification" : "summary",
        type,
        PatternDraft.config(type).put("prompt", "{{trigger.text}}"),
        root,
        ""
      );
    if (actions.contains("TEXT_FORMATTER")) {
      String parent;
      if (results.isEmpty()) {
        parent = add(
          "message",
          "JSON_MAPPER",
          fields(Map.of("text", "{{trigger.text|trim}}")),
          root
        );
      } else parent = add(
        "report",
        "JSON_MAPPER",
        fields(results),
        leaves.toArray(String[]::new)
      );
      action(
        "display",
        "TEXT_FORMATTER",
        Composer.obj().put(
          "text",
          results.isEmpty() ? "{{input.text}}" : "Result: {{input}}"
        ),
        parent,
        "text"
      );
    }
    // Messages are explicit trigger input. Do not forward arbitrary API results or private fields.
    if (delivery) {
      String message = add(
        "outgoing",
        "TEXT_FORMATTER",
        Composer.obj().put("text", "{{trigger.message|trim}}"),
        root
      );
      for (String type : List.of(
        "SMTP_EMAIL",
        "SLACK_WEBHOOK",
        "DISCORD_WEBHOOK"
      ))
        if (actions.contains(type)) action(
          type.split("_")[0].toLowerCase(Locale.ROOT),
          type,
          PatternDraft.config(type).put("text", "{{input.text}}"),
          message,
          ""
        );
    }
    if (results.isEmpty()) results.put("accepted", "{{eligible.value}}");
    add(
      "results",
      "JSON_MAPPER",
      fields(results),
      leaves.toArray(String[]::new)
    );
    String title = titles.isEmpty()
      ? "Filter records"
      : String.join(" + ", titles.stream().limit(3).toList());
    graph.graph.put(
      "name",
      title + (titles.size() > 3 ? " + " + (titles.size() - 3) + " more" : "")
    );
    Workflows.safe(graph.graph);
    new Plan(graph.graph);
    return new PatternDraft.Preview(
      graph.graph,
      "Local adaptation · " +
        results.size() +
        " result " +
        (results.size() == 1 ? "field" : "fields") +
        ". Uses sample mappings and a manual start. Original connections, approvals and unsupported services are omitted. " +
        (delivery ? "Live delivery requires confirmDelivery=true. " : "") +
        "Test uses mock services."
    );
  }
}
