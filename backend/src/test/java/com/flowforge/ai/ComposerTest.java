package com.flowforge.ai;

import static org.junit.jupiter.api.Assertions.*;

import com.flowforge.graph.Plan;
import org.junit.jupiter.api.Test;

class ComposerTest {

  @Test
  void composesNewBranchesAndParallelActions() {
    var plan = new Plan(
      new Composer().build(
        "Webhook, if amount exceeds 100 then Slack and Discord otherwise log"
      )
    );
    assertEquals(5, plan.nodes.size());
    assertEquals(
      "{{trigger.amount}}",
      plan.nodes.get("step1").at("/config/left").asText()
    );
    assertEquals(100, plan.nodes.get("step1").at("/config/right").intValue());
    assertEquals(
      2,
      plan.outgoing
        .get("step1")
        .stream()
        .filter(e -> Plan.route(e).equals("true"))
        .count()
    );
    assertEquals("false", Plan.route(plan.incoming.get("step4").getFirst()));
  }

  @Test
  void schedulesReadsAndDelays() {
    var plan = new Plan(
      new Composer().build(
        "Every weekday at 4:30 pm fetch https://example.org/list then wait 2 minutes then email"
      )
    );
    assertEquals(
      "0 30 16 ? * MON-FRI",
      plan.nodes.get("trigger").at("/config/cron").asText()
    );
    assertEquals(120, plan.nodes.get("step2").at("/config/seconds").intValue());
    assertEquals("SMTP_EMAIL", Plan.type(plan.nodes.get("step3")));
    assertThrows(IllegalArgumentException.class, () ->
      new Composer().build("Every 0 minutes email")
    );
    assertThrows(IllegalArgumentException.class, () ->
      new Composer().build("Fetch https://user@example.org/data")
    );
    assertThrows(IllegalArgumentException.class, () ->
      new Composer().build("Webhook if broken then Slack")
    );
  }

  @Test
  void retrievesOnlyStructuralExamples() {
    var hits = Patterns.find("webhook slack", 0, 6, false);
    assertTrue(hits.records() > 100000);
    assertTrue(hits.distinct() < hits.records());
    assertEquals(6, hits.items().size());
    assertTrue(
      hits
        .items()
        .stream()
        .allMatch(h -> h.steps().toString().toLowerCase().contains("slack"))
    );
    assertFalse(Patterns.context(hits).contains("https://"));
    assertFalse(Patterns.context(hits).equals("[]"));
  }
}
