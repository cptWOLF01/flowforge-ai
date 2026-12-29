package com.flowforge.ai;

import static com.flowforge.common.Data.*;
import static org.junit.jupiter.api.Assertions.*;

import com.flowforge.nodes.Registry;
import java.util.*;
import org.junit.jupiter.api.Test;

class PatternDraftTest {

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
      "{\"input\":{\"value\":true},\"trigger\":{\"number\":12.345,\"text\":\"red,blue\",\"value\":true,\"date\":\"2026-01-20\",\"items\":[1,1,2]}}"
    );
    var shapes = new HashSet<String>();
    int connected = 0,
      partial = 0,
      original = 0;
    for (var row : rows) {
      if (row.mode() == PatternDraft.Mode.REFERENCE) continue;
      if (row.id() < 17257) original++;
      var graph = PatternDraft.preview(row).draft();
      if (row.mode() == PatternDraft.Mode.CONNECTED) {
        connected++;
        assertEquals(row.types().split(",").length, graph.path("nodes").size());
        assertEquals(row.links().split(",").length, graph.path("edges").size());
      } else partial++;
      graph.remove("name");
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
      "Catalog audit connected=" +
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
}
