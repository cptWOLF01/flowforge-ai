package com.flowforge.execution;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.flowforge.graph.Plan;
import java.util.*;

public final class Decisions {

  public record Step(String status, String route, JsonNode output) {}

  public record Decision(String status, ObjectNode inputs) {}

  public static Decision decide(
    Plan plan,
    String node,
    Map<String, Step> state
  ) {
    var inputs = JSON.createObjectNode();
    boolean waiting = false,
      failed = false;
    for (var edge : plan.incoming.get(node)) {
      String source = required(edge, "source");
      Step s = state.get(source);
      switch (s.status) {
        case "SKIPPED" -> {
        }
        case "FAILED" -> {
          if (Plan.route(edge).equals("error")) inputs.set(source, s.output);
          else failed = true;
        }
        case "SUCCEEDED" -> {
          if (Plan.route(edge).equals(s.route)) inputs.set(source, s.output);
        }
        default -> waiting = true;
      }
    }
    boolean any = plan.nodes
      .get(node)
      .path("config")
      .path("join")
      .asText()
      .equals("ANY_SUCCESS");
    String result = waiting
      ? "PENDING"
      : inputs.isEmpty() || (failed && !any)
        ? "SKIPPED"
        : "READY";
    return new Decision(result, inputs);
  }
}
