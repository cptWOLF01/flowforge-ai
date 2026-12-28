package com.flowforge.simulation;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.flowforge.nodes.*;
import com.flowforge.workflow.Workflows;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
public class Simulator {

  final Registry registry;

  Simulator(Registry registry) {
    this.registry = registry;
  }

  @PostMapping("/api/v1/nodes/test")
  Object test(@RequestBody JsonNode request) throws Exception {
    Workflows.safe(request);
    var node = request.path("node");
    var sample = request.path("sample");
    check(
      Catalog.types.containsKey(required(node, "type")),
      "Unsupported node"
    );
    var ctx = JSON.createObjectNode();
    if (sample.path("outputs").isObject()) ctx.setAll(
      (ObjectNode) sample.get("outputs")
    );
    ctx.set("trigger", sample.path("trigger"));
    ctx.set(
      "input",
      sample.has("input") ? sample.get("input") : sample.path("trigger")
    );
    ctx.set("variables", sample.path("variables"));
    return registry.run(owner(), node, ctx, true, sample.path("mocks"));
  }
}
