package com.flowforge.workflow;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.flowforge.credentials.Vault;
import com.flowforge.execution.Runs;
import com.flowforge.graph.Plan;
import java.util.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/workflows")
@Transactional
public class Workflows {

  final JdbcTemplate db;
  final Vault vault;
  final Runs runs;

  Workflows(JdbcTemplate db, Vault vault, Runs runs) {
    this.db = db;
    this.vault = vault;
    this.runs = runs;
  }

  public static void safe(JsonNode n) {
    if (n.isObject()) n.fields().forEachRemaining(e -> {
      check(
        !e
          .getKey()
          .matches(
            "(?i).*(password|secret|token|api_?key|authorization|cookie).*"
          ),
        "Use a credential reference"
      );
      safe(e.getValue());
    });
    if (n.isArray()) n.forEach(Workflows::safe);
    if (n.isTextual()) check(
      !n
        .asText()
        .matches(
          "(?is).*(bearer |https://(hooks.slack.com|discord.com/api/webhooks)|[?&](key|token|api_key)=).*"
        ),
      "Use a credential reference"
    );
  }

  @GetMapping
  Object list(
    @RequestParam(defaultValue = "0") int page,
    @RequestParam(defaultValue = "") String status,
    @RequestParam(defaultValue = "") String q,
    @RequestParam(defaultValue = "false") boolean oldest
  ) {
    check(page >= 0 && page <= 1000000 && q.length() <= 150, "Invalid search");
    return db.queryForList(
      """
      select id,draft->>'name' name,status,updated,published,revision from workflows
      where owner=? and status!='ARCHIVED' and (?='' or status=?)
      and strpos(lower(draft->>'name'),lower(?))>0
      order by updated
      """ +
        (oldest ? "asc" : "desc") +
        ",id limit 100 offset ?",
      owner(),
      status,
      status,
      q,
      100 * page
    );
  }

  @PostMapping
  Object create(@RequestBody JsonNode draft) {
    safe(draft);
    vault.validate(owner(), draft, true);
    for (var n : draft.path("nodes"))
      if (n.path("config").hasNonNull("credentialId")) {
        var c = n.path("config");
        vault.secret(
          owner(),
          UUID.fromString(required(c, "credentialId")),
          vault.destination(Plan.type(n), c)
        );
      }
    return Map.of(
      "id",
      db.queryForObject(
        "insert into workflows(owner,draft) values(?,?::jsonb) returning id",
        UUID.class,
        owner(),
        draft.toString()
      )
    );
  }

  @PostMapping("/import")
  Object importDefinition(@RequestBody JsonNode draft) {
    safe(draft);
    vault.validate(owner(), draft, false);
    return create(draft);
  }

  @GetMapping("/{id}")
  Map<String, Object> get(@PathVariable UUID id) {
    var row = db.queryForMap(
      "select id,draft::text,revision,status,published from workflows where id=? and owner=? and status!='ARCHIVED' for update",
      id,
      owner()
    );
    row.put("draft", json(row.get("draft").toString()));
    return row;
  }

  @PatchMapping("/{id}")
  Object save(@PathVariable UUID id, @RequestBody JsonNode body) {
    JsonNode draft = body.path("draft");
    safe(draft);
    check(
      draft.path("schemaVersion").asInt() == 1 &&
        draft.path("nodes").isArray() &&
        draft.path("edges").isArray(),
      "Invalid draft"
    );
    int revision = body.path("revision").asInt(-1);
    if (
      db.update(
        "update workflows set draft=?::jsonb,revision=revision+1,updated=now() where id=? and owner=? and revision=? and status!='ARCHIVED'",
        draft.toString(),
        id,
        owner(),
        revision
      ) != 1
    ) throw new org.springframework.web.server.ResponseStatusException(
      HttpStatus.CONFLICT,
      "Draft changed in another window"
    );
    return Map.of("revision", revision + 1);
  }

  @DeleteMapping("/{id}")
  void archive(@PathVariable UUID id) {
    get(id);
    state(id, "ARCHIVED");
  }

  @PostMapping("/{id}/duplicate")
  Object copy(@PathVariable UUID id) {
    var draft = (ObjectNode) get(id).get("draft");
    return create(draft.put("name", required(draft, "name") + " copy"));
  }

  @PostMapping("/{id}/validate")
  Object validate(@PathVariable UUID id) {
    return vault
      .validate(owner(), (JsonNode) get(id).get("draft"), false)
      .order;
  }

  int snapshot(UUID id, JsonNode draft, String message, boolean release) {
    int version = db.queryForObject(
      "insert into workflow_versions select ?,coalesce(max(version),0)+1,?::jsonb,?,?,now() from workflow_versions where workflow=? returning version",
      Integer.class,
      id,
      draft.toString(),
      message,
      release,
      id
    );
    if (release) {
      db.update(
        "update workflows set published=?,status='INACTIVE' where id=?",
        version,
        id
      );
      state(id, "INACTIVE");
    }
    return version;
  }

  @PostMapping("/{id}/publish")
  Object publish(
    @PathVariable UUID id,
    @RequestParam(defaultValue = "Published") String description
  ) {
    var draft = (JsonNode) get(id).get("draft");
    vault.validate(owner(), draft, false);
    return snapshot(id, draft, description, true);
  }

  @GetMapping("/{id}/versions")
  Object versions(@PathVariable UUID id) {
    get(id);
    return db.queryForList(
      "select version,description,created from workflow_versions where workflow=? and released order by version desc",
      id
    );
  }

  @GetMapping("/{id}/versions/{version}")
  JsonNode version(@PathVariable UUID id, @PathVariable int version) {
    get(id);
    return json(
      db.queryForObject(
        "select definition::text from workflow_versions where workflow=? and version=? and released",
        String.class,
        id,
        version
      )
    );
  }

  @PostMapping("/{id}/versions/{version}/restore")
  Object restore(@PathVariable UUID id, @PathVariable int version) {
    var old = version(id, version);
    vault.validate(owner(), old, false);
    db.update(
      "update workflows set draft=?::jsonb,revision=revision+1 where id=?",
      old.toString(),
      id
    );
    return snapshot(id, old, "Restored v" + version, true);
  }

  void state(UUID id, String state) {
    db.update("update workflows set status=? where id=?", state, id);
    db.update("delete from workflow_schedules where workflow=?", id);
    db.update(
      "insert into audit_logs(owner,action) values(?,?)",
      owner(),
      state + " " + id
    );
  }

  @PostMapping("/{id}/deactivate")
  void off(@PathVariable UUID id) {
    get(id);
    state(id, "INACTIVE");
  }

  @PostMapping("/{id}/activate")
  void activate(@PathVariable UUID id) {
    var row = get(id);
    check(row.get("published") != null, "Publish first");
    Plan p = vault.validate(
      owner(),
      version(id, (int) row.get("published")),
      false
    );
    var trigger = p.nodes.get(p.trigger);
    var c = trigger.get("config");
    state(id, "ACTIVE");
    if (!Plan.type(trigger).equals("WEBHOOK_TRIGGER")) db.update(
      "update webhook_endpoints set credential=null where workflow=?",
      id
    );
    if (Plan.type(trigger).equals("WEBHOOK_TRIGGER")) db.update(
      "insert into webhook_endpoints(workflow,credential) values(?,?) on conflict(workflow) do update set credential=excluded.credential",
      id,
      UUID.fromString(required(c, "credentialId"))
    );
    if (Plan.type(trigger).equals("SCHEDULED_TRIGGER")) db.update(
      "insert into workflow_schedules values(?,?,?,?)",
      id,
      required(c, "cron"),
      required(c, "zone"),
      c.path("misfire").asText("SKIP")
    );
  }

  @PostMapping("/{id}/{operation:execute|simulate}")
  @ResponseStatus(HttpStatus.ACCEPTED)
  Object run(
    @PathVariable UUID id,
    @PathVariable String operation,
    @RequestBody JsonNode sample,
    @RequestHeader(value = "Idempotency-Key", required = false) String key
  ) {
    boolean sim = operation.equals("simulate");
    var row = sim
      ? get(id)
      : db.queryForMap(
          "select published from workflows where id=? and owner=? and status!='ARCHIVED' for share",
          id,
          owner()
        );
    check(
      key == null || key.matches("[A-Za-z0-9_.:-]{1,200}"),
      "Invalid idempotency key"
    );
    safe(sample);
    check(
      sample.isObject() && sample.toString().length() < 262144,
      "Invalid input"
    );
    check(sim || row.get("published") != null, "Publish before running");
    int v = sim
      ? snapshot(id, (JsonNode) row.get("draft"), "Simulation", false)
      : (int) row.get("published");
    return Map.of(
      "id",
      runs.start(
        owner(),
        id,
        v,
        sample,
        sim,
        key == null ? null : operation + ":" + key
      )
    );
  }
}
