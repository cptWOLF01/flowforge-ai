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
    @RequestParam(defaultValue = "") String status
  ) {
    return db.queryForList(
      """
      select e.id,e.workflow,v.definition->>'name' name,e.version,e.status,e.created,e.finished,e.simulation
      from workflow_executions e join workflows w on w.id=e.workflow join workflow_versions v using(workflow,version)
      where w.owner=? and (?='' or e.status=?) order by e.created desc limit 50 offset ?
      """,
      owner(),
      status,
      status,
      page * 50
    );
  }

  Map<String, Object> owned(UUID id, boolean lock) {
    var row = db.queryForMap(
      """
      select e.id,e.workflow,v.definition::text graph,e.version,e.status,e.created,e.finished,e.simulation,e.sample::text sample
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
      select n.node,n.status,n.input::text,n.output::text,n.error,n.started,n.finished,
      (select count(*) from node_execution_attempts a where a.run=n.run and a.node=n.node) attempts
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
    @RequestHeader(value = "Last-Event-ID", defaultValue = "0") long last
  ) {
    owned(id, false);
    var out = new SseEmitter(90000L);
    var active = new java.util.concurrent.atomic.AtomicBoolean(true);
    out.onCompletion(() -> active.set(false));
    Thread.startVirtualThread(() -> {
      try {
        long cursor = last;
        out.send(SseEmitter.event().name("snapshot").data(id));
        for (int i = 0; i < 320 && active.get(); i++) {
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
  @PostMapping("/executions/{id}/{op:pause|resume|cancel|retry|restart}")
  Object control(@PathVariable UUID id, @PathVariable String op) {
    var row = owned(id, true);
    String status = (String) row.get("status");
    boolean sim = (boolean) row.get("simulation");
    var plan = new Plan((JsonNode) row.get("graph"));
    if (op.equals("restart")) return Map.of(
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
    boolean running = Set.of("QUEUED", "RUNNING", "WAITING").contains(status);
    String next = switch (op) {
      case "pause" -> {
        check(running, "Run is not active");
        yield "PAUSED";
      }
      case "resume" -> {
        check(status.equals("PAUSED"), "Run is not paused");
        yield "RUNNING";
      }
      case "cancel" -> {
        check(
          running || Set.of("PAUSED", "NEEDS_REVIEW").contains(status),
          "Already finished"
        );
        db.update("delete from execution_jobs where run=?", id);
        db.update(
          "update node_execution_attempts set status='CANCELLED',finished=now() where run=? and finished is null",
          id
        );
        db.update(
          "update node_executions set status='CANCELLED',finished=now() where run=? and status in ('RUNNING','READY','PENDING','RETRY_WAIT')",
          id
        );
        yield "CANCELLED";
      }
      default -> {
        check(
          Set.of("FAILED", "NEEDS_REVIEW").contains(status),
          "Nothing to retry"
        );
        db.update(
          "update node_executions set status='PENDING',finished=null where run=? and status='SKIPPED'",
          id
        );
        for (String node : db.queryForList(
          "select node from node_executions where run=? and status in ('FAILED','NEEDS_REVIEW')",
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

  @GetMapping("/admin/users")
  Object admin() {
    return db.queryForList(
      "select email,role from users join user_roles on id=owner order by email limit 100"
    );
  }
}
