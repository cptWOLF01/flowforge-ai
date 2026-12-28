package com.flowforge.worker;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.flowforge.execution.*;
import com.flowforge.execution.Decisions.Step;
import com.flowforge.graph.Plan;
import com.flowforge.nodes.*;
import java.util.*;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Queue implements JobTransport {

  final JdbcTemplate db;
  final Runs runs;

  final io.micrometer.core.instrument.MeterRegistry metrics;

  public Queue(
    JdbcTemplate db,
    Runs runs,
    io.micrometer.core.instrument.MeterRegistry metrics
  ) {
    this.metrics = metrics;
    this.db = db;
    this.runs = runs;
  }

  public record Job(
    String worker,
    UUID run,
    String node,
    long fence,
    int attempt,
    UUID user,
    Plan plan,
    ObjectNode context,
    boolean simulation,
    JsonNode mocks,
    boolean unsafe
  ) {}

  Map<String, Step> steps(UUID run) {
    Map<String, Step> state = new HashMap<>();
    db.query(
      "select node,status,route,output::text from node_executions where run=?",
      r -> {
        state.put(
          r.getString(1),
          new Step(
            r.getString(2),
            r.getString(3),
            r.getString(4) == null ? NullNode.instance : json(r.getString(4))
          )
        );
      },
      run
    );
    return state;
  }

  @Transactional
  public Job claim(String worker) {
    Map<String, Object> row;
    try {
      row = db.queryForMap(
        """
        select j.*,e.sample::text payload,e.simulation,w.owner,v.definition::text graph
        from execution_jobs j join workflow_executions e on j.run=e.id
        join workflows w on e.workflow=w.id join workflow_versions v on v.workflow=w.id and v.version=e.version
        where e.status in ('QUEUED','RUNNING','WAITING') and j.due<=now() and (j.lease is null or j.lease<now())
        order by j.priority desc,j.due limit 1 for update of e,j skip locked
        """
      );
    } catch (EmptyResultDataAccessException empty) {
      return null;
    }
    UUID run = (UUID) row.get("run");
    String node = (String) row.get("node");
    Plan plan = new Plan(json((String) row.get("graph")));
    var def = plan.nodes.get(node);
    boolean sim = (boolean) row.get("simulation");
    boolean unsafe = !sim && Catalog.unsafe(Plan.type(def), def.get("config"));
    long fence = (long) row.get("fence") + 1;
    int attempt = (int) row.get("attempt") + 1;
    if (row.get("lease") != null) {
      db.update(
        "update node_execution_attempts set finished=now(),status='EXPIRED' where run=? and node=? and finished is null",
        run,
        node
      );
      if (unsafe || attempt > 5) {
        review(run, node);
        return null;
      }
    }
    db.update(
      "update execution_jobs set worker=?,lease=now()+interval '45 seconds',fence=?,attempt=? where run=? and node=?",
      worker,
      fence,
      attempt,
      run,
      node
    );
    db.update(
      "update workflow_executions set status='RUNNING' where id=?",
      run
    );
    db.update(
      "insert into node_execution_attempts(run,node,attempt,status) values(?,?,?,'RUNNING')",
      run,
      node,
      attempt
    );
    var sample = json((String) row.get("payload"));
    var trigger = sample.path("trigger").isMissingNode()
      ? sample
      : sample.get("trigger");
    var ctx = JSON.createObjectNode();
    ctx.set("trigger", trigger);
    var vars = ctx.putObject("variables");
    var state = steps(run);
    Set<String> upstream = new HashSet<>();
    upstream.add(node);
    for (String id : plan.order.reversed())
      if (upstream.contains(id)) for (var edge : plan.incoming.get(id))
        upstream.add(edge.get("source").asText());
    for (String id : plan.order)
      if (upstream.contains(id) && state.get(id).status().equals("SUCCEEDED")) {
        var output = state.get(id).output();
        ctx.set(id, output);
        if (Plan.type(plan.nodes.get(id)).equals("SET_VARIABLE")) vars.setAll(
          (ObjectNode) output
        );
      }
    var inputs = Decisions.decide(plan, node, state).inputs();
    JsonNode input = node.equals(plan.trigger)
      ? trigger
      : inputs.size() == 1 && !Plan.type(def).equals("MERGE")
        ? inputs.elements().next()
        : inputs;
    ctx.set("input", input);
    db.update(
      "update node_executions set status='RUNNING',input=?::jsonb,started=now(),finished=null,error=null where run=? and node=?",
      input.toString(),
      run,
      node
    );
    runs.event(run, null, "RUNNING");
    runs.event(run, node, "RUNNING");
    return new Job(
      worker,
      run,
      node,
      fence,
      attempt,
      (UUID) row.get("owner"),
      plan,
      ctx,
      sim,
      sample.path("mocks"),
      unsafe
    );
  }

  void review(UUID run, String node) {
    db.update("delete from execution_jobs where run=? and node=?", run, node);
    db.update(
      "update node_executions set status='NEEDS_REVIEW',error='Outcome uncertain',finished=now() where run=? and node=?",
      run,
      node
    );
    db.update(
      "update workflow_executions set status='NEEDS_REVIEW' where id=?",
      run
    );
    runs.event(run, node, "NEEDS_REVIEW");
  }

  public void heartbeat(String worker) {
    db.update(
      "update execution_jobs set lease=now()+interval '45 seconds' where worker=? and lease>now()",
      worker
    );
  }

  @Transactional
  public void finish(
    Job j,
    Registry.Result result,
    String error,
    int retrySeconds,
    boolean uncertain
  ) {
    UUID run = j.run;
    String node = j.node;
    String status = db.queryForObject(
      "select status from workflow_executions where id=? for update",
      String.class,
      run
    );
    if (
      db.update(
        "update execution_jobs set lease=null,worker=null where run=? and node=? and fence=? and lease>now() and worker=?",
        run,
        node,
        j.fence,
        j.worker
      ) != 1
    ) return;
    String next = uncertain
      ? "NEEDS_REVIEW"
      : error == null
        ? "SUCCEEDED"
        : retrySeconds > 0
          ? "RETRY_WAIT"
          : "FAILED";
    db.update(
      "update node_execution_attempts set finished=now(),status=? where run=? and node=? and finished is null",
      next,
      run,
      node
    );
    if (uncertain) {
      review(run, node);
      return;
    }
    if (retrySeconds > 0) {
      db.update(
        "update execution_jobs set due=now()+?*interval '1 second' where run=? and node=?",
        retrySeconds,
        run,
        node
      );
      db.update(
        "update node_executions set status=?,error=? where run=? and node=?",
        next,
        error,
        run,
        node
      );
      runs.event(run, node, next);
      return;
    }
    db.update("delete from execution_jobs where run=? and node=?", run, node);
    String output =
      result == null
        ? JSON.createObjectNode().put("error", error).toString()
        : result.output().toString();
    db.update(
      "update node_executions set status=?,output=?::jsonb,route=?,error=?,finished=now() where run=? and node=?",
      next,
      output,
      result == null ? "error" : result.route(),
      error,
      run,
      node
    );
    if (error != null) db.update(
      "insert into dead_letter_jobs(run,node,error) values(?,?,?)",
      run,
      node,
      error
    );
    db.update(
      "insert into execution_logs(run,node,message) values(?,?,?)",
      run,
      node,
      error == null ? next : error
    );
    runs.event(run, node, next);
    advance(run, j.plan, j.simulation, status);
  }

  public void advance(UUID run, Plan plan, boolean simulation, String status) {
    var state = steps(run);
    for (String id : plan.order)
      if (state.get(id).status().equals("PENDING")) {
        var decision = Decisions.decide(plan, id, state);
        if (decision.status().equals("PENDING")) continue;
        var n = plan.nodes.get(id);
        if (decision.status().equals("READY")) runs.ready(
          run,
          id,
          !simulation && Plan.type(n).equals("DELAY")
            ? n.path("config").path("seconds").asInt()
            : 0
        );
        else {
          db.update(
            "update node_executions set status='SKIPPED',finished=now() where run=? and node=?",
            run,
            id
          );
          runs.event(run, id, "SKIPPED");
        }
        state.put(id, new Step(decision.status(), null, null));
      }
    if (status.equals("NEEDS_REVIEW") || status.equals("PAUSED")) return;
    if (
      state
        .values()
        .stream()
        .noneMatch(s -> s.status().equals("RUNNING")) &&
      db.queryForObject(
        "select count(*) from execution_jobs where run=? and due>now()",
        Integer.class,
        run
      ) > 0
    ) db.update(
      "update workflow_executions set status='WAITING' where id=?",
      run
    );
    if (
      state
        .values()
        .stream()
        .allMatch(s ->
          Set.of("SUCCEEDED", "SKIPPED", "FAILED").contains(s.status())
        )
    ) {
      boolean failed = state
        .entrySet()
        .stream()
        .anyMatch(
          e ->
            e.getValue().status().equals("FAILED") &&
            plan.outgoing
              .get(e.getKey())
              .stream()
              .noneMatch(
                edge ->
                  Plan.route(edge).equals("error") &&
                  state
                    .get(edge.get("target").asText())
                    .status()
                    .equals("SUCCEEDED")
              )
        );
      String terminal = failed ? "FAILED" : "SUCCEEDED";
      db.update(
        "update workflow_executions set status=?,finished=now() where id=?",
        terminal,
        run
      );
      var duration = db.queryForObject(
        "select (extract(epoch from (finished-created))*1000)::bigint from workflow_executions where id=?",
        Long.class,
        run
      );
      metrics
        .timer("forge.execution.duration", "status", terminal)
        .record(duration, java.util.concurrent.TimeUnit.MILLISECONDS);
      runs.event(run, null, terminal);
    }
  }
}
