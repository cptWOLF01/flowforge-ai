package com.flowforge.ai;

import static com.flowforge.common.Data.*;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowforge.execution.Decisions;
import com.flowforge.graph.Plan;
import com.flowforge.nodes.Registry;
import java.util.*;
import org.junit.jupiter.api.Test;

class PatternDraftTest {

  @Test
  void preservesBranchesBeforeUnsupportedSteps() {
    var result = PatternDraft.prefix(
      "Test",
      new String[] {
        "manualTrigger",
        "if",
        "slack",
        "discord",
        "unsupported",
        "emailSend",
      },
      "0:0:1,1:0:2,1:1:3,2:0:4,4:0:5"
    );
    assertEquals(4, result.draft().path("nodes").size());
    assertEquals("false", result.draft().at("/edges/2/sourceHandle").asText());
    assertFalse(result.draft().toString().contains("SMTP_EMAIL"));
  }

  @Test
  void linksCompatibleFieldsOnly() {
    var encoded = PatternDraft.build(
      "Text",
      new String[] { "base64encode", "textSplit" },
      "",
      false
    ).draft();
    assertEquals("parts", encoded.at("/edges/0/target").asText());
    assertEquals("trigger", encoded.at("/edges/1/source").asText());
    var draft = PatternDraft.build(
      "Text",
      new String[] { "textSplit", "count", "formatDate" },
      "",
      false
    ).draft();
    assertEquals("step1", draft.at("/edges/1/source").asText());
    assertEquals("{{input.items}}", draft.at("/nodes/2/config/items").asText());
    assertEquals("trigger", draft.at("/edges/2/source").asText());
  }

  @Test
  void verifiesLocalOutputs() throws Exception {
    var registry = new Registry(null);
    var ctx = json(
      "{\"trigger\":{\"number\":12.345,\"text\":\"red,blue\",\"items\":[\"red\",\"blue\"]}}"
    );
    for (var pair : Map.of(
      "TEXT_SPLIT",
      "{\"items\":[\"red\",\"blue\"]}",
      "TEXT_JOIN",
      "{\"text\":\"red, blue\"}",
      "TEXT_REPLACE",
      "{\"text\":\"orange,blue\"}",
      "COUNT_ITEMS",
      "{\"count\":2}",
      "ROUND_NUMBER",
      "{\"number\":12.35}",
      "BASE64_ENCODE",
      "{\"text\":\"cmVkLGJsdWU=\"}"
    ).entrySet()) {
      var n = JSON.createObjectNode()
        .put("id", "action")
        .put("type", pair.getKey());
      n.set("config", PatternDraft.config(pair.getKey()));
      assertEquals(
        pair.getValue(),
        registry
          .run(null, n, ctx, true, JSON.createObjectNode())
          .output()
          .toString()
      );
    }
  }

  @Test
  void auditCatalog() throws Exception {
    var rows = Patterns.Library.rows;
    assertEquals(124992, rows.size());
    var registry = new Registry(null);
    var context = json(
      "{\"input\":{\"value\":true,\"items\":[1,1,2],\"text\":\"red,blue\",\"number\":12.345},\"trigger\":{\"number\":12.345,\"text\":\"red,blue\",\"value\":true,\"date\":\"2026-01-20\",\"items\":[1,1,2]}}"
    );
    var shapes = new HashSet<String>();
    var localShapes = new HashSet<String>();
    int local = 0,
      services = 0;
    int retained = 0,
      suggested = 0;
    int connected = 0,
      partial = 0,
      original = 0;
    for (var row : rows) {
      if (row.mode() == PatternDraft.Mode.REFERENCE) continue;
      if (row.id() < 17257) original++;
      var preview = PatternDraft.preview(row);
      if (preview.warning().startsWith("Partial workflow")) retained++;
      if (
        preview.warning().startsWith("Partial starter") &&
        !preview.warning().contains("· 0 suggested")
      ) suggested++;
      var graph = preview.draft();
      if (row.mode() == PatternDraft.Mode.CONNECTED) {
        connected++;
        assertEquals(row.types().split(",").length, graph.path("nodes").size());
        assertEquals(row.links().split(",").length, graph.path("edges").size());
      } else partial++;
      graph.put("name", "Audit");
      if (preview.warning().startsWith("Local adaptation")) {
        local++;
        localShapes.add(graph.toString());
        var plan = new Plan(graph);
        if (
          plan.nodes
            .values()
            .stream()
            .anyMatch(n ->
              com.flowforge.nodes.Catalog.types.get(Plan.type(n)).external()
            )
        ) services++;
        var result = execute(
          plan,
          json(
            "{\"text\":\"red,blue\",\"value\":true,\"message\":\"Hello\",\"number\":12.345,\"items\":[\"red\",\"blue\"],\"date\":\"2026-01-20\",\"index\":1,\"confirmDelivery\":true}"
          )
        );
        assertTrue(result.isObject() && !result.isEmpty());
        if (plan.nodes.containsKey("count")) assertEquals(
          2,
          result.path("count").asInt()
        );
        continue;
      }
      if (!shapes.add(graph.toString())) continue;
      for (var node : graph.path("nodes")) {
        assertFalse(node.path("config").has("credentialId"));
        if (node.path("type").asText().endsWith("_TRIGGER")) continue;
        var mocks = JSON.createObjectNode();
        mocks.putObject(node.path("id").asText()).put("ok", true);
        registry.run(null, node, context, true, mocks);
      }
    }
    System.out.println(
      "Local adaptations=" +
        local +
        " distinct=" +
        localShapes.size() +
        " external=" +
        services
    );
    assertEquals(45502, local);
    System.out.println(
      "Catalog audit retained=" +
        retained +
        " suggested=" +
        suggested +
        " connected=" +
        connected +
        " partial=" +
        partial +
        " originalConvertible=" +
        original +
        " distinctDrafts=" +
        shapes.size() +
        " combinations=" +
        Patterns.find("", 0, 6, false, "PARTIAL").matches()
    );
    assertTrue(
      Patterns.find("split text", 0, 6, false, "PARTIAL").matches() > 0
    );
    assertTrue(Patterns.find("Slack", 0, 6, false, "CONNECTED").matches() > 0);
    assertTrue(connected > 0 && partial > 0);
    assertThrows(IllegalArgumentException.class, () ->
      new Patterns().preview(-1)
    );
    assertThrows(IllegalArgumentException.class, () ->
      new Patterns().preview(0)
    );
  }

  private final Registry runtime = new Registry(null);

  private JsonNode execute(Plan plan, JsonNode trigger) throws Exception {
    var states = new HashMap<String, Decisions.Step>();
    var context = JSON.createObjectNode();
    var mocks = JSON.createObjectNode();
    for (String id : plan.order) {
      var node = plan.nodes.get(id);
      assertFalse(node.path("config").has("credentialId"));
      var input = trigger;
      if (!id.equals(plan.trigger)) {
        var d = Decisions.decide(plan, id, states);
        assertEquals("READY", d.status(), id);
        input =
          d.inputs().size() == 1 ? d.inputs().elements().next() : d.inputs();
      }
      context.set("input", input);
      mocks.set(
        id,
        json(
          "{\"statusCode\":200,\"body\":{\"items\":[\"first\",\"second\"]},\"simulated\":true}"
        )
      );
      var result = runtime.run(null, node, context, true, mocks);
      states.put(
        id,
        new Decisions.Step("SUCCEEDED", result.route(), result.output())
      );
      context.set(id, result.output());
    }
    return context.path("results");
  }

  @Test
  void checksDeliveryAndActualOutputs() throws Exception {
    var draft = PatternDraft.build(
      "Example",
      new String[] { "choosefromlist", "count", "slack", "showresult" },
      "",
      false
    );
    var plan = new Plan(draft.draft());
    var input = json(
      "{\"items\":[\"a\",\"b\",\"c\"],\"index\":2,\"message\":\"hello\",\"confirmDelivery\":false}"
    );
    assertThrows(IllegalArgumentException.class, () -> execute(plan, input));
    ((com.fasterxml.jackson.databind.node.ObjectNode) input).put(
      "confirmDelivery",
      true
    );
    var out = execute(plan, input);
    assertEquals("c", out.path("selected").asText());
    assertEquals(3, out.path("count").asInt());
    assertTrue(out.path("display").asText().contains("\"count\":3"));
  }
}
