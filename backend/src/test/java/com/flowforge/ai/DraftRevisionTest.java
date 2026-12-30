package com.flowforge.ai;

import static com.flowforge.common.Data.*;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class DraftRevisionTest {

  @Test
  void editsOnlyTheSelectedSetting() {
    var graph = new Composer().build(
      "Whenever the numeric field amount is greater than or equal to 500, notify Slack otherwise log"
    );
    assertEquals("gte", graph.at("/nodes/1/config/operator").asText());
    var updated = DraftRevision.edit(graph, "Change the threshold to 800");
    assertEquals(500, graph.at("/nodes/1/config/right").asInt());
    assertEquals(800, updated.at("/nodes/1/config/right").asInt());
    assertEquals(graph.path("edges"), updated.path("edges"));
    assertThrows(IllegalArgumentException.class, () ->
      DraftRevision.edit(graph, "Add Discord")
    );
    updated = DraftRevision.edit(updated, "Add Discord on the false branch");
    assertEquals("false", updated.at("/edges/3/sourceHandle").asText());
    assertEquals("step1", updated.at("/edges/3/source").asText());
    DraftCheck.verify(updated, json("{\"amount\":700}"));
    DraftCheck.verify(updated, json("{\"amount\":801}"));
    var scheduled = DraftRevision.edit(
      updated,
      "Run every weekday at 4:30 pm IST"
    );
    assertEquals(
      "0 30 16 ? * MON-FRI",
      scheduled.at("/nodes/0/config/cron").asText()
    );
    assertEquals("Asia/Kolkata", scheduled.at("/nodes/0/config/zone").asText());
  }

  @Test
  void checksIntermediateDataAndDelivery() {
    var unique = new Composer().build(
      "Split text on commas then count unique items"
    );
    assertEquals("REMOVE_DUPLICATES", unique.at("/nodes/2/type").asText());
    var graph = new Composer().build(
      "Split the incoming text on commas, remove duplicates and count the unique items."
    );
    assertEquals("COUNT_ITEMS", graph.at("/nodes/3/type").asText());
    DraftCheck.verify(graph, json("{\"text\":\"one,two,one\"}"));
    assertThrows(IllegalArgumentException.class, () ->
      DraftCheck.verify(graph, json("{}"))
    );
    var notice = DraftRevision.edit(graph, "Add Slack");
    assertThrows(IllegalArgumentException.class, () ->
      LocalModel.checkIntent(notice, "Count items")
    );
    LocalModel.checkIntent(notice, "Count items and notify Slack");
    assertEquals(
      "DISCORD_WEBHOOK",
      DraftRevision.edit(notice, "Replace Slack with Discord")
        .at("/nodes/4/type")
        .asText()
    );
    assertThrows(IllegalArgumentException.class, () ->
      DraftRevision.edit(
        new Composer().build("Webhook then Slack"),
        "Run daily at 8 am"
      )
    );
  }

  @Test
  void checksCompactBranchContext() {
    var graph = new Composer().build("If amount>=20 log otherwise Slack");
    var plan = json(DraftRevision.compact(graph, json("{\"amount\":30}")));
    assertEquals("false", plan.at("/steps/3/route").asText());
    assertEquals(1, plan.at("/steps/3/from").asInt());
    assertFalse(plan.toString().contains("position"));
  }
}
