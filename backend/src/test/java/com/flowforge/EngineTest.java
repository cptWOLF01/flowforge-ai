package com.flowforge;

import static com.flowforge.common.Data.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.node.*;
import com.flowforge.connectors.Connectors;
import com.flowforge.execution.Decisions;
import com.flowforge.execution.Decisions.Step;
import com.flowforge.graph.*;
import com.flowforge.nodes.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class EngineTest {

  ObjectNode graph(int count) {
    var g = JSON.createObjectNode()
      .put("name", "Benchmark")
      .put("schemaVersion", 1);
    var nodes = g.putArray("nodes");
    var edges = g.putArray("edges");
    for (int i = 0; i < count; i++) {
      nodes
        .addObject()
        .put("id", "n" + i)
        .put("type", i == 0 ? "MANUAL_TRIGGER" : "LOG")
        .putObject("config");
      if (i > 0) edges
        .addObject()
        .put("id", "e" + i)
        .put("source", "n" + (i - 1))
        .put("target", "n" + i);
    }
    return g;
  }

  @Test
  void cycle() {
    var g = graph(100);
    assertEquals("n99", new Plan(g).order.getLast());
    for (int i = 1; i < 100; i++) {
      var edges = (ArrayNode) g.get("edges");
      edges
        .addObject()
        .put("source", "n99")
        .put("target", "n" + i);
      assertThrows(IllegalArgumentException.class, () -> new Plan(g));
      edges.remove(edges.size() - 1);
    }
  }

  @Test
  void invalidReferences() {
    var g = graph(3);
    var cfg = (ObjectNode) g.at("/nodes/1/config");
    cfg.put("value", "{{n2.text}}");
    assertThrows(IllegalArgumentException.class, () -> new Plan(g));
    cfg.removeAll();
    ((ObjectNode) g.at("/nodes/2")).put("id", "n1");
    assertThrows(IllegalArgumentException.class, () -> new Plan(g));
  }

  @Test
  void mapping() {
    var ctx = json(
      """
      {"trigger":{"items":[{"value":5}],"name":"test","optional":null}}
      """
    );
    assertEquals(
      5,
      Expressions.resolve(
        TextNode.valueOf("{{trigger.items[0].value}}"),
        ctx
      ).intValue()
    );
    assertEquals(
      "TEST",
      Expressions.resolve(
        TextNode.valueOf("{{trigger.name | upper}}"),
        ctx
      ).asText()
    );
    assertTrue(
      Expressions.resolve(
        TextNode.valueOf("{{trigger.optional | default:true}}"),
        ctx
      ).booleanValue()
    );
    assertThrows(IllegalArgumentException.class, () ->
      Expressions.resolve(TextNode.valueOf("{{trigger.bad}}"), ctx)
    );
  }

  @Test
  void inactiveBranch() {
    var g = graph(4);
    var edges = (ArrayNode) g.get("edges");
    ((ObjectNode) edges.get(1)).put("source", "n0");
    edges.addObject().put("source", "n1").put("target", "n3");
    var state = new HashMap<String, Step>();
    state.put("n1", new Step("SUCCEEDED", "inactive", NullNode.instance));
    state.put("n2", new Step("RUNNING", null, null));
    assertEquals(
      "PENDING",
      Decisions.decide(new Plan(g), "n3", state).status()
    );
    state.put("n2", new Step("SUCCEEDED", "success", TextNode.valueOf("yes")));
    var result = Decisions.decide(new Plan(g), "n3", state);
    assertEquals("READY", result.status());
    assertEquals(1, result.inputs().size());
    state.put("n1", new Step("FAILED", "error", NullNode.instance));
    assertEquals(
      "SKIPPED",
      Decisions.decide(new Plan(g), "n3", state).status()
    );
    ((ObjectNode) g.at("/nodes/3/config")).put("join", "ANY_SUCCESS");
    assertEquals("READY", Decisions.decide(new Plan(g), "n3", state).status());
  }

  @Test
  void simulationIsolation() throws Exception {
    var connector = mock(Connectors.class);
    var registry = new Registry(connector);
    for (var entry : Catalog.types.entrySet())
      if (entry.getValue().external()) {
        var node = JSON.createObjectNode()
          .put("type", entry.getKey())
          .put("id", "action");
        node.putObject("config");
        assertThrows(IllegalArgumentException.class, () ->
          registry.run(UUID.randomUUID(), node, json("{}"), true, json("{}"))
        );
        registry.run(
          UUID.randomUUID(),
          node,
          json("{}"),
          true,
          JSON.createObjectNode().put("action", true)
        );
      }
    verifyNoInteractions(connector);
  }

  @Test
  void benchmark() {
    var g = graph(100);
    long[] times = new long[500];
    for (int i = -100; i < times.length; i++) {
      long t = System.nanoTime();
      assertEquals(100, new Plan(g).nodes.size());
      if (i >= 0) times[i] = System.nanoTime() - t;
    }
    Arrays.sort(times);
    System.out.printf(
      "Plan 100 nodes p50 %.3f p95 %.3f p99 %.3f ms%n",
      times[249] / 1e6,
      times[474] / 1e6,
      times[494] / 1e6
    );
  }
}
