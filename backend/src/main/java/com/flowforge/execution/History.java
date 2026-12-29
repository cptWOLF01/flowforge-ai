package com.flowforge.execution;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import com.flowforge.graph.Plan;
import com.flowforge.worker.Queue;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1")
public class History {

  final JdbcTemplate db;
  final Runs runs;
  final Queue queue;

  History(JdbcTemplate db, Runs runs, Queue queue) {
    this.db = db;
    this.runs = runs;
    this.queue = queue;
  }

  @GetMapping("/executions")
  Object list(
    @RequestParam(defaultValue = "0") int page,
    @RequestParam(defaultValue = "") String status,
    @RequestParam(defaultValue = "") String q,
    @RequestParam(defaultValue = "false") boolean oldest
  ) {
    check(page >= 0 && page <= 1000000 && q.length() <= 150, "Invalid search");
    return db.queryForList(
      """
      select e.id,e.workflow,v.definition->>'name' name,e.version,e.status,e.created,e.finished,e.simulation
      from workflow_executions e join workflows w on w.id=e.workflow join workflow_versions v using(workflow,version)
      where w.owner=? and (?='' or e.status=?) and strpos(lower(v.definition->>'name'),lower(?))>0
      order by e.created
      """ +
        (oldest ? "asc" : "desc") +
        ",e.id limit 50 offset ?",
      owner(),
      status,
      status,
      q,
      page * 50
    );
  }

  Map<String, Object> owned(UUID id, boolean lock) {
    var row = db.queryForMap(
      """
      select e.id,e.cancel_intent,e.workflow,v.definition::text graph,e.version,e.status,e.created,e.finished,e.simulation,e.sample::text sample
      from workflow_executions e join workflows w on w.id=e.workflow join workflow_versions v using(workflow,version)
      where w.owner=? and e.id=?
      """ + (lock ? " for update of e" : ""),
      owner(),
      id
    );
    for (String key : List.of("graph", "sample"))
      row.put(key, json(row.get(key).toString()));
    return row;
  }

  @GetMapping("/executions/{id}")
  Object get(@PathVariable UUID id) {
    var row = owned(id, false);
    row.put("nodes", nodes(id));
    return row;
  }

  @GetMapping("/executions/{id}/nodes")
  Object nodes(@PathVariable UUID id) {
    owned(id, false);
    var list = db.queryForList(
      """
      select n.node,n.status,n.route,n.input::text,n.output::text,n.error,n.started,n.finished,
      (select count(*) from node_execution_attempts a where a.run=n.run and a.node=n.node) attempts,
      (select max(a.id) from node_execution_attempts a where a.run=n.run and a.node=n.node) as attempt_id
      from node_executions n where run=? order by started nulls last,node
      """,
      id
    );
    for (var row : list)
      for (String key : List.of("input", "output"))
        if (row.get(key) != null) row.put(key, json(row.get(key).toString()));
    return list;
  }

  @GetMapping("/executions/{id}/logs")
  Object logs(@PathVariable UUID id) {
    owned(id, false);
    return db.queryForList(
      "select * from execution_logs where run=? order by id",
      id
    );
  }

  @GetMapping(value = "/executions/{id}/events", produces = "text/event-stream")
  SseEmitter stream(
    @PathVariable UUID id,
    @CookieValue("access") String access,
    @RequestHeader(value = "Last-Event-ID", defaultValue = "0") long last
  ) {
    owned(id, false);
    var sessionHash = com.flowforge.auth.Security.hash(access);
    UUID user = owner();
    var out = new SseEmitter(90000L);
    var active = new java.util.concurrent.atomic.AtomicBoolean(true);
    out.onCompletion(() -> active.set(false));
    Thread.startVirtualThread(() -> {
      try {
        long cursor = last;
        out.send(SseEmitter.event().name("snapshot").data(id));
        for (int i = 0; i < 320 && active.get(); i++) {
          if (
            i % 4 == 0 &&
            !db.queryForObject(
              "select exists(select from refresh_tokens where owner=? and access_hash=? and expires>clock_timestamp())",
              Boolean.class,
              user,
              sessionHash
            )
          ) break;
          var rows = db.queryForList(
            "select id,node,status,created from execution_events where run=? and id>? order by id limit 100",
            id,
            cursor
          );
          for (var row : rows) {
            cursor = (long) row.get("id");
            out.send(
              SseEmitter.event()
                .id("" + cursor)
                .data(row)
            );
          }
          if (i % 40 == 0) out.send(SseEmitter.event().comment("heartbeat"));
          Thread.sleep(250);
        }
        out.complete();
      } catch (Exception e) {
        out.completeWithError(e);
      }
    });
    return out;
  }

  @Transactional
  @PostMapping("/executions/{id}/review/{node}")
  Object reconcile(
    @PathVariable UUID id,
    @PathVariable String node,
    @RequestBody JsonNode body
  ) {
    var run = owned(id, true);
    check(
      "NEEDS_REVIEW".equals(run.get("status")),
      "Run is not awaiting review"
    );
    long attempt = body.path("attemptId").asLong(-1);
    String decision = required(body, "decision");
    check(
      Set.of("APPLIED", "NOT_APPLIED").contains(decision),
      "Invalid review decision"
    );
    var output = body.path("output");
    boolean applied = decision.equals("APPLIED");
    boolean cancelling = (boolean) run.get("cancel_intent");
    if (applied) {
      check(
        !output.isMissingNode() && output.toString().length() < 262144,
        "Provide the confirmed output"
      );
      com.flowforge.workflow.Workflows.safe(output);
    }
    check(
      db.update(
        """
        insert into review_decisions(attempt,actor,decision)
        select ?,?,? from node_executions n where n.run=? and n.node=? and n.status='NEEDS_REVIEW'
        and ?=(select max(id) from node_execution_attempts a where a.run=n.run and a.node=n.node)
        on conflict do nothing
        """,
        attempt,
        owner(),
        decision,
        id,
        node,
        attempt
      ) == 1,
      "Review is stale or already resolved"
    );
    db.update(
      "insert into audit_logs(owner,action) values(?,?)",
      owner(),
      "REVIEW " + id + " " + node + " " + attempt + " " + decision
    );
    if (applied) {
      db.update(
        "update node_executions set status='SUCCEEDED',output=?::jsonb,route='success',error=null,finished=now() where run=? and node=?",
        output.toString(),
        id,
        node
      );
      runs.event(id, node, "SUCCEEDED");
    } else if (cancelling) {
      db.update(
        "update node_executions set status='CANCELLED',error=null,finished=now() where run=? and node=?",
        id,
        node
      );
      runs.event(id, node, "CANCELLED");
    } else runs.ready(id, node, 0);
    if (
      db.queryForObject(
        "select count(*) from node_executions where run=? and status='NEEDS_REVIEW'",
        Integer.class,
        id
      ) == 0
    ) {
      if (cancelling) queue.cancelOutstanding(id);
      else {
        db.update(
          "update workflow_executions set status='RUNNING' where id=?",
          id
        );
        runs.event(id, null, "RUNNING");
        queue.advance(
          id,
          new Plan((JsonNode) run.get("graph")),
          (boolean) run.get("simulation"),
          "RUNNING"
        );
      }
    }
    return Map.of("id", id);
  }

  @Transactional
  @PostMapping("/executions/{id}/{op:pause|resume|cancel|retry|restart}")
  Object control(@PathVariable UUID id, @PathVariable String op) {
    var row = owned(id, true);
    String status = (String) row.get("status");
    boolean sim = (boolean) row.get("simulation");
    var plan = new Plan((JsonNode) row.get("graph"));
    check(
      !Set.of("NEEDS_REVIEW", "CANCEL_REQUESTED").contains(status),
      "Resolve outstanding actions first"
    );
    boolean inflight = db.queryForObject(
      "select exists(select from execution_jobs where run=? and lease is not null)",
      Boolean.class,
      id
    );
    if (op.equals("restart")) {
      check(
        Set.of("FAILED", "CANCELLED", "SUCCEEDED").contains(status),
        "Only finished runs can restart"
      );
      return Map.of(
        "id",
        runs.start(
          owner(),
          (UUID) row.get("workflow"),
          (int) row.get("version"),
          (JsonNode) row.get("sample"),
          sim,
          null
        )
      );
    }
    // A drained pause may retain expired leases for recovery on resume.
    if (op.equals("cancel") && status.equals("PAUSED") && inflight) {
      db.update(
        "update workflow_executions set cancel_intent=true where id=?",
        id
      );
      queue.cancelOutstanding(id);
      return Map.of("id", id);
    }
    boolean running = Set.of("QUEUED", "RUNNING", "WAITING").contains(status);
    String next = switch (op) {
      case "pause" -> {
        check(running, "Run is not active");
        yield inflight ? "PAUSING" : "PAUSED";
      }
      case "resume" -> {
        check(status.equals("PAUSED"), "Run is not paused");
        yield "RUNNING";
      }
      case "cancel" -> {
        check(
          running || Set.of("PAUSED", "PAUSING").contains(status),
          "Already finished"
        );
        db.update(
          "update workflow_executions set cancel_intent=true where id=?",
          id
        );
        if (inflight) yield "CANCEL_REQUESTED";
        db.update(
          "update node_executions set status='CANCELLED',finished=now() where run=? and status in ('READY','PENDING','RETRY_WAIT')",
          id
        );
        db.update("delete from execution_jobs where run=?", id);
        yield "CANCELLED";
      }
      default -> {
        check(status.equals("FAILED"), "Nothing to retry");
        db.update(
          "update node_executions set status='PENDING',finished=null where run=? and status='SKIPPED'",
          id
        );
        for (String node : db.queryForList(
          "select node from node_executions where run=? and status='FAILED'",
          String.class,
          id
        ))
          runs.ready(id, node, 0);
        yield "RUNNING";
      }
    };
    db.update(
      "update workflow_executions set status=?,finished=case when ?='CANCELLED' then now() end where id=?",
      next,
      next,
      id
    );
    runs.event(id, null, next);
    if (next.equals("RUNNING")) queue.advance(id, plan, sim, next);
    return Map.of("id", id);
  }

  @GetMapping("/dashboard")
  Object dashboard() {
    var data = db.queryForMap(
      """
      select count(*) total,count(*) filter(where e.status='SUCCEEDED') succeeded,count(*) filter(where e.status='FAILED') failed,
      round(avg(extract(epoch from e.finished-e.created))::numeric,2) seconds
      from workflow_executions e join workflows w on e.workflow=w.id where owner=?
      """,
      owner()
    );
    data.putAll(
      db.queryForMap(
        "select count(*) workflows,count(*) filter(where status='ACTIVE') active from workflows where owner=? and status!='ARCHIVED'",
        owner()
      )
    );
    data.put(
      "trend",
      db.queryForList(
        "select e.created::date AS day,count(*) runs from workflow_executions e join workflows w on e.workflow=w.id where owner=? group by 1 order by 1 desc limit 14",
        owner()
      )
    );
    data.put(
      "usage",
      db.queryForList(
        "select n->>'type' AS type,count(*) AS uses from workflows w cross join lateral jsonb_array_elements(w.draft->'nodes') n where w.owner=? group by 1 order by 2 desc limit 6",
        owner()
      )
    );
    return data;
  }

  @GetMapping("/admin/audit")
  Object audit(@RequestParam(defaultValue = "0") long after) {
    check(after >= 0, "Invalid audit cursor");
    return db.queryForList(
      "select id,owner,action,created from audit_logs where id>? order by id limit 500",
      after
    );
  }

  @GetMapping("/admin/users")
  Object admin() {
    return db.queryForList(
      "select email,role from users join user_roles on id=owner order by email limit 100"
    );
  }
}
