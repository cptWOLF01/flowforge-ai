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
  final LocalModel model;

  Drafts(
    Templates templates,
    Connectors remote,
    Vault vault,
    LocalModel model
  ) {
    this.templates = templates;
    this.remote = remote;
    this.vault = vault;
    this.model = model;
  }

  @GetMapping("/api/v1/ai/local")
  Object availability() {
    return Map.of("ready", model.ready());
  }

  @PostMapping("/api/v1/ai/generate")
  Object draft(@RequestBody JsonNode request) throws Exception {
    String prompt = required(request, "prompt").strip();
    String change = request.path("change").asText("").strip();
    check(
      prompt.length() + change.length() < 3000 && change.length() <= 500,
      "Shorten the prompt or change."
    );
    Workflows.safe(request);
    if (
      (prompt + " " + change)
        .toLowerCase(Locale.ROOT)
        .matches(
          "(?s).*(execute[ _-]*command|read[ _-]*binary[ _-]*file|move[ _-]*binary[ _-]*data).*"
        )
    ) throw new IllegalArgumentException(
      "This pattern needs binary file access or command execution, which Flow Forge does not support. Try the File metadata validation template for a size check."
    );
    String selected = request.path("provider").asText("");
    check(
      selected.isBlank() || selected.equals("qwen"),
      "Unknown local provider"
    );
    String previous = "";
    if (!change.isBlank()) {
      check(
        request.path("draft") instanceof ObjectNode &&
          request.path("draft").path("nodes").size() <= 30 &&
          request.path("draft").toString().length() < 64000,
        "Provide a small draft to revise."
      );
      var current = (ObjectNode) request.get("draft");
      for (var n : current.path("nodes"))
        check(
          !n.path("config").hasNonNull("credentialId"),
          "Remove credentials before revising a draft."
        );
      var sample = request.path("sample");
      check(
        request.path("credentialId").asText("").isEmpty(),
        "Revisions are local only."
      );
      if (selected.equals("qwen")) check(
        sample.isObject() && sample.toString().length() < 8192,
        "Provide the previous sample."
      );
      var edited = DraftRevision.edit(current, change);
      if (edited != null) {
        if (selected.equals("qwen")) DraftCheck.verify(edited, sample);
        var answer = JSON.createObjectNode()
          .put("local", true)
          .put("provider", "edit")
          .put(
            "warning",
            "Applied the requested edit locally. Review the changed steps and test before publishing."
          );
        answer.set("draft", edited);
        if (selected.equals("qwen")) answer.set("sample", sample);
        return answer;
      }
      check(
        selected.equals("qwen"),
        "Try “Change the threshold to 80”, “Run every weekday at 9 am”, “Add Slack” or edit your original prompt."
      );
      previous = DraftRevision.compact(current, sample);
    }
    if (selected.equals("qwen")) {
      check(
        request.path("credentialId").asText("").isBlank(),
        "Local AI does not use credentials."
      );
      var result = change.isBlank()
        ? model.generate(prompt)
        : model.generate(prompt, previous, change);
      String warning =
        "Sample path checked locally with simulated services. Review destinations and test other branches before publishing.";
      try {
        vault.validate(owner(), result.graph(), false);
      } catch (RuntimeException ex) {
        warning += " Assign required credentials and review allowed hosts.";
      }
      return Map.of(
        "provider",
        "qwen",
        "local",
        true,
        "draft",
        result.graph(),
        "sample",
        result.sample(),
        "warning",
        warning,
        "suggestions",
        Patterns.find(prompt, 0, 20, true)
          .suggestions()
          .stream()
          .filter(s -> !s.equals("summarize"))
          .toList()
      );
    }
    var matches = Patterns.find(prompt, 0, 20, true);
    Provider provider = this::local;
    boolean local = true;
    if (
      request.hasNonNull("credentialId") &&
      !request.get("credentialId").asText().isBlank()
    ) {
      local = false;
      provider = text -> {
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
              ". Reference shapes from similar workflows (zero-based, illustrative only, never invent unsupported integrations): " +
              Patterns.context(matches) +
              ". Build a complete acyclic graph with one trigger. Use short descriptive ASCII node IDs, explicit sourceHandle routes for each branch, and map data from upstream IDs using {{id.field}}. Include unique edge IDs. Never include secrets or credential IDs. Request: " +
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
    }
    var graph = provider.generate(prompt);
    Workflows.safe(graph);
    for (var node : graph.path("nodes")) {
      if ("HTTP_REQUEST".equals(node.path("type").asText())) staticAddress(
        required(node.path("config"), "url")
      );
      check(
        !node.path("config").hasNonNull("credentialId"),
        "Assign credentials in the editor"
      );
    }
    new Plan(graph);
    String warning = "";
    try {
      vault.validate(owner(), graph, false);
    } catch (RuntimeException e) {
      warning = "Check credentials and allowed hosts before publishing";
    }
    if (local) warning = (
      "Local draft • Verify mapped fields, schedules, destinations and sample values. " +
      warning
    ).trim();
    return Map.of(
      "draft",
      graph,
      "warning",
      warning,
      "local",
      local,
      "suggestions",
      matches.suggestions()
    );
  }

  // Only compose known, validated operations in the offline provider.
  ObjectNode local(String prompt) {
    check(
      !prompt.contains(". Main connections:"),
      "Full reference structures need a model provider. Choose Use supported steps or describe the trigger and actions."
    );
    String p = prompt.toLowerCase(Locale.ROOT);
    if (
      p.matches("(?s).*\\btickets?\\b.*") &&
      p.contains("canc") &&
      !p.matches(
        "(?s).*\\b(refund|email|webhook|slack|discord|daily|if|otherwise|schedule|sms)\\b.*"
      )
    ) return templates.examples.get(7).deepCopy();
    boolean custom =
      p.matches(
        "(?s).*\\b(if|otherwise|unless|delay|wait|classify|summari[sz]e|log|deduplicate|parse json|weekday|weekdays)\\b.*"
      ) ||
      p.contains("split ") ||
      p.contains("count ") ||
      p.contains("https://") ||
      p.contains("every ") ||
      p.contains(" at ");
    boolean standardPayment =
      p.matches("(?s).*(payment|checkout|receipt|transaction).*") &&
      !p.matches(
        "(?s).*(above|below|greater than|exceeds|over [0-9]|slack|discord).*"
      );
    if (
      custom &&
      !standardPayment &&
      !p.contains("job") &&
      !p.contains("github") &&
      !p.contains("registration")
    ) return new Composer().build(prompt);
    int index = p.matches("(?s).*(payment|checkout|receipt|transaction).*")
      ? 6
      : p.contains("github")
        ? 1
        : p.contains("job")
          ? 2
          : p.contains("customer") || p.contains("registration")
            ? 3
            : p.contains("parallel") || p.contains("merge")
              ? 4
              : p.contains("retry") || p.contains("retries")
                ? 5
                : p.matches("(?s).*(api|fetch|http|request).*")
                  ? 0
                  : -1;
    boolean slack = p.contains("slack"),
      discord = p.contains("discord"),
      mail = p.contains("email") || p.contains("e-mail");
    check(
      index >= 0 || slack || discord || mail,
      "Local drafts support payments, API requests, notifications, jobs, GitHub, registration, parallel reports and retries. Try one of these or select a provider."
    );
    ObjectNode graph = templates.examples.get(Math.max(0, index)).deepCopy();
    ArrayNode nodes = (ArrayNode) graph.get("nodes"),
      edges = (ArrayNode) graph.get("edges");
    if (index == 2) {
      var city = java.util.regex.Pattern.compile(
        "(?i)\\b(?:in|location[: ]+) +([a-z]{2,32})(?=,|\\.| and|$)"
      ).matcher(prompt);
      if (city.find()) ((ObjectNode) nodes.get(2).get("config")).put(
        "right",
        city.group(1)
      );
    }
    if (index < 0 || index == 0) return new Composer().build(prompt);
    if (index == 4) {
      ObjectNode first = (ObjectNode) nodes.get(0);
      if (p.contains("webhook")) first.put("type", "WEBHOOK_TRIGGER");
      else if (
        p.contains("daily") ||
        p.contains("every morning") ||
        p.contains("hourly")
      ) {
        first.put("type", "SCHEDULED_TRIGGER");
        first
          .putObject("config")
          .put("zone", "UTC")
          .put("cron", p.contains("hourly") ? "0 0 * * * ?" : "0 0 9 * * ?")
          .put("misfire", "SKIP");
      }
      String from = nodes
        .get(nodes.size() - 1)
        .get("id")
        .asText();
      for (String type : List.of(
        "SMTP_EMAIL",
        "SLACK_WEBHOOK",
        "DISCORD_WEBHOOK"
      )) {
        if (
          !(type.equals("SMTP_EMAIL")
            ? mail
            : type.equals("SLACK_WEBHOOK")
              ? slack
              : discord)
        ) continue;
        String id = "notify" + nodes.size();
        ObjectNode n = nodes.addObject().put("id", id).put("type", type);
        n.putObject("position")
          .put("x", nodes.size() * 300)
          .put("y", edges.size() * 150);
        ObjectNode config = n
          .putObject("config")
          .put("text", "Workflow update: {{input}}");
        if (type.equals("SMTP_EMAIL")) config
          .put("to", "demo@example.org")
          .put("subject", "Workflow update");
        edges
          .addObject()
          .put("id", "to_" + id)
          .put("source", from)
          .put("target", id)
          .put("sourceHandle", "success");
      }
    }
    return graph;
  }
}
