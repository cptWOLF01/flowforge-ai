package com.flowforge.ai;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowforge.execution.Decisions;
import com.flowforge.graph.Plan;
import com.flowforge.nodes.*;
import java.util.*;

// Runs the active sample path synchronously. No database, network, scheduler or credentials.
final class DraftCheck {

  static void verify(JsonNode graph, JsonNode sample) {
    var plan = new Plan(graph);
    var registry = new Registry(null);
    var state = new HashMap<String, Decisions.Step>();
    var ctx = JSON.createObjectNode();
    var mocks = JSON.createObjectNode();
    for (String id : plan.order) {
      var node = plan.nodes.get(id);
      String type = Plan.type(node);
      JsonNode input = sample;
      if (!plan.trigger.equals(id)) {
        var decision = Decisions.decide(plan, id, state);
        if (!decision.status().equals("READY")) {
          state.put(id, new Decisions.Step("SKIPPED", "", JSON.nullNode()));
          continue;
        }
        var values = decision.inputs();
        input =
          values.size() == 1 && !type.equals("MERGE")
            ? values.elements().next()
            : values;
      }
      ctx.set("input", input);
      if (Catalog.types.get(type).external()) {
        mocks.set(
          id,
          type.equals("HTTP_REQUEST")
            ? json(
                "{\"statusCode\":200,\"body\":{\"items\":[{\"title\":\"Java developer\",\"location\":\"Pune\"}]}}"
              )
            : json("{\"simulated\":true}")
        );
      }
      try {
        var result = registry.run(null, node, ctx, true, mocks);
        ctx.set(id, result.output());
        state.put(
          id,
          new Decisions.Step("SUCCEEDED", result.route(), result.output())
        );
      } catch (Exception invalid) {
        throw new IllegalArgumentException(
          "Sample failed at " +
            id +
            " (" +
            type +
            "). Check the input field names, types and mappings."
        );
      }
    }
  }
}
