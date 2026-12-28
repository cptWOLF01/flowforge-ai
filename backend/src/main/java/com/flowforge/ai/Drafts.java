package com.flowforge.ai;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.flowforge.connectors.Connectors;
import com.flowforge.credentials.Vault;
import com.flowforge.graph.Plan;
import com.flowforge.nodes.*;
import com.flowforge.templates.Templates;
import com.flowforge.workflow.Workflows;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
public class Drafts {

  interface Provider {
    JsonNode generate(String prompt) throws Exception;
  }

  final Templates templates;
  final Connectors remote;
  final Vault vault;

  Drafts(Templates templates, Connectors remote, Vault vault) {
    this.templates = templates;
    this.remote = remote;
    this.vault = vault;
  }

  @PostMapping("/api/v1/ai/generate")
  Object draft(@RequestBody JsonNode request) throws Exception {
    String prompt = required(request, "prompt");
    check(prompt.length() < 3000, "Shorten the prompt");
    Workflows.safe(request);
    Provider provider = text -> {
      String p = text.toLowerCase(Locale.ROOT);
      return templates.examples
        .get(
          p.contains("job")
            ? 2
            : p.contains("github")
              ? 1
              : p.contains("customer")
                ? 3
                : p.contains("parallel")
                  ? 4
                  : p.contains("retry")
                    ? 5
                    : 0
        )
        .deepCopy();
    };
    if (
      request.hasNonNull("credentialId") &&
      !request.get("credentialId").asText().isBlank()
    ) provider = text -> {
      var config = JSON.createObjectNode()
        .put("credentialId", required(request, "credentialId"))
        .put("model", "gpt-4o-mini")
        .put("jsonResponse", true)
        .put(
          "prompt",
          "Return only a workflow JSON object following this example " +
            templates.examples.get(0) +
            " and this catalogue " +
            JSON.writeValueAsString(Catalog.types) +
            ". Omit credentials. Request: " +
            text
        );
      return json(
        remote
          .invoke(
            new Registry.Context(
              owner(),
              "TEXT_GENERATION",
              config,
              NullNode.instance
            )
          )
          .at("/body/choices/0/message/content")
          .asText()
      );
    };
    var graph = provider.generate(prompt);
    Workflows.safe(graph);
    new Plan(graph);
    String warning = "";
    try {
      vault.validate(owner(), graph, false);
    } catch (RuntimeException e) {
      warning = "Check credentials and allowed hosts before publishing";
    }
    return Map.of("draft", graph, "warning", warning);
  }
}
