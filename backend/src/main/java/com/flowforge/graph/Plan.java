package com.flowforge.graph;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.flowforge.nodes.Catalog;
import java.time.*;
import java.util.*;

public class Plan {

  public final Map<String, JsonNode> nodes = new LinkedHashMap<>();
  public final Map<String, List<JsonNode>> incoming = new LinkedHashMap<>(),
    outgoing = new LinkedHashMap<>();
  public final List<String> order = new ArrayList<>();
  public final String trigger;

  public static String type(JsonNode n) {
    return required(n, "type");
  }

  public static String route(JsonNode e) {
    return e.path("sourceHandle").asText("success");
  }

  public Plan(JsonNode graph) {
    check(graph.path("schemaVersion").asInt() == 1, "Unsupported schema");
    required(graph, "name");
    check(
      graph.path("nodes").isArray() &&
        graph.path("edges").isArray() &&
        graph.path("nodes").size() <= 200 &&
        graph.path("edges").size() <= 800,
      "Invalid graph size"
    );
    check(graph.toString().length() <= 524288, "Definition is too large");
    String start = null;
    for (var n : graph.path("nodes")) {
      String id = required(n, "id"),
        t = type(n);
      check(
        id.matches("[\\w-]{1,64}") &&
          !Set.of("input", "variables").contains(id) &&
          nodes.put(id, n) == null,
        "Invalid or duplicate node " + id
      );
      if (n.has("position")) check(
        n.at("/position/x").isNumber() && n.at("/position/y").isNumber(),
        "Invalid position"
      );
      var def = Catalog.types.get(t);
      check(def != null, "Unsupported type " + t);
      if (t.endsWith("_TRIGGER")) {
        check(start == null, "Only one trigger allowed");
        start = id;
      } else check(!id.equals("trigger"), "Reserved identifier");
      var c = n.path("config");
      check(c.isObject(), "Missing configuration");
      for (var key : def.required())
        check(
          c.hasNonNull(key) &&
            (!c.get(key).isTextual() || !c.get(key).asText().isBlank()),
          id + " requires " + key
        );
      if (c.hasNonNull("credentialId")) UUID.fromString(
        required(c, "credentialId")
      );
      if (Set.of("IF", "FILTER", "VALIDATION", "ARRAY_FILTER").contains(t)) {
        check(
          Set.of(
            "eq",
            "ne",
            "lt",
            "gt",
            "lte",
            "gte",
            "contains",
            "exists"
          ).contains(c.path("operator").asText()) &&
            (c.has("left") || t.equals("ARRAY_FILTER")) &&
            (c.has("right") || "exists".equals(c.path("operator").asText())),
          "Invalid comparison"
        );
      }
      if (t.equals("TEXT_JOIN") || t.equals("TEXT_SPLIT")) check(
        c.path("separator").isTextual() &&
          (!t.equals("TEXT_SPLIT") || !c.path("separator").asText().isEmpty()),
        "Set a text separator"
      );
      if (t.equals("HTTP_REQUEST")) check(
        Set.of("GET", "POST", "PUT", "PATCH", "DELETE").contains(
          c.get("method").asText()
        ),
        "Invalid method"
      );
      if (t.equals("SCHEDULED_TRIGGER")) {
        check(
          org.quartz.CronExpression.isValidExpression(c.get("cron").asText()),
          "Invalid cron"
        );
        check(
          ZoneId.getAvailableZoneIds().contains(c.get("zone").asText()),
          "Invalid time zone"
        );
      }
      if (t.equals("MERGE")) check(
        Set.of("ALL_ACTIVE", "ANY_SUCCESS").contains(c.get("join").asText()),
        "Invalid join"
      );
      if (t.equals("DELAY")) check(
        c.path("seconds").canConvertToInt() &&
          c.path("seconds").asInt() >= 0 &&
          c.path("seconds").asInt() <= 86400,
        "Invalid delay"
      );
      if (t.equals("SWITCH")) {
        Set<String> routes = new HashSet<>(List.of("error", "default"));
        check(c.path("cases").size() <= 16, "Too many switch cases");
        for (var option : c.path("cases"))
          check(
            option.isTextual() &&
              !option.asText().isBlank() &&
              routes.add(option.asText()),
            "Use distinct string cases"
          );
      }
      if (t.equals("SWITCH")) check(
        c.path("cases").isArray(),
        "Expected cases"
      );
      incoming.put(id, new ArrayList<>());
      outgoing.put(id, new ArrayList<>());
    }
    check(start != null, "Add a trigger");
    trigger = start;
    Set<String> seen = new HashSet<>(),
      edgeIds = new HashSet<>();
    for (var e : graph.path("edges")) {
      if (e.has("id")) check(
        edgeIds.add(required(e, "id")),
        "Duplicate edge identifier"
      );
      String a = required(e, "source"),
        b = required(e, "target"),
        r = route(e);
      check(
        nodes.containsKey(a) &&
          nodes.containsKey(b) &&
          !b.equals(start) &&
          seen.add(a + ":" + b + ":" + r),
        "Invalid connection"
      );
      String t = type(nodes.get(a));
      check(
        !t.equals("STOP") &&
          (r.equals("error") ||
            switch (t) {
              case "IF" -> Set.of("true", "false").contains(r);
              case "SWITCH" -> r.equals("default") ||
                nodes
                  .get(a)
                  .path("config")
                  .path("cases")
                  .toString()
                  .contains(TextNode.valueOf(r).toString());
              default -> r.equals("success");
            }),
        "Invalid route " + r
      );
      incoming.get(b).add(e);
      outgoing.get(a).add(e);
    }
    Map<String, Integer> degree = new HashMap<>();
    incoming.forEach((id, list) -> degree.put(id, list.size()));
    var ready = new ArrayDeque<String>();
    ready.add(start);
    Map<String, Set<String>> ancestors = new HashMap<>();
    while (!ready.isEmpty()) {
      String id = ready.remove();
      order.add(id);
      Set<String> refs = new HashSet<>(
        List.of("input", "trigger", "variables")
      );
      for (var e : incoming.get(id)) {
        String parent = e.get("source").asText();
        refs.add(parent);
        refs.addAll(ancestors.get(parent));
      }
      Expressions.validate(nodes.get(id).path("config"), refs);
      ancestors.put(id, refs);
      for (var edge : outgoing.get(id)) {
        String next = edge.get("target").asText();
        if (degree.merge(next, -1, Integer::sum) == 0) ready.add(next);
      }
    }
    check(order.size() == nodes.size(), "Cycle or unreachable node");
  }
}
