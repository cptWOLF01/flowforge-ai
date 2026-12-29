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

  // Cache only validated immutable definitions, never credentials or execution data.
  // The full JSON is the key, so a different version cannot reuse an old plan.
  private final Map<String, Plan> plans = new LinkedHashMap<>(96, 0.75f, true) {
    protected boolean removeEldestEntry(Map.Entry<String, Plan> eldest) {
      return size() > 96;
    }
  };

  private synchronized Plan compiled(String graph) {
    if (graph.length() > 32768) return new Plan(json(graph));
    return plans.computeIfAbsent(graph, text -> new Plan(json(text)));
  }

  @org.springframework.beans.factory.annotation.Value("${LEASE_SECONDS:45}")
  int leaseSeconds;

  @org.springframework.beans.factory.annotation.Value("${OWNER_SLOTS:12}")
  int ownerSlots;

  @org.springframework.beans.factory.annotation.Value("${HEARTBEAT_MS:10000}")
  int renewalMs;

  @jakarta.annotation.PostConstruct
  void validateSettings() {
    check(
      ownerSlots > 0 &&
        leaseSeconds >= 3 &&
        renewalMs >= 100 &&
        leaseSeconds * 1000L >= renewalMs * 3L,
      "Invalid worker capacity or lease timings"
    );
  }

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
        with candidate as materialized (
        select j.*,e.sample::text payload,e.simulation,w.owner,v.definition::text graph
        from execution_jobs j join workflow_executions e on j.run=e.id
        join workflows w on e.workflow=w.id join workflow_versions v on v.workflow=w.id and v.version=e.version
        where e.status in ('QUEUED','RUNNING','WAITING') and j.due<=now() and (j.lease is null or j.lease<now())
        and w.owner not in (select f.owner from execution_jobs busy join workflow_executions x on x.id=busy.run
          join workflows f on f.id=x.workflow where busy.lease>now() group by f.owner having count(*) >= ?)
        order by j.priority desc,j.due limit 1 for update of e,j skip locked
        )
        select candidate.*,nextval('job_fences') as token,
          pg_advisory_xact_lock(hashtextextended(owner::text,42)) as owner_lock from candidate
        """,
        ownerSlots
      );
    } catch (EmptyResultDataAccessException empty) {
      return null;
    }
    UUID run = (UUID) row.get("run");
    String node = (String) row.get("node");
    Plan plan = compiled((String) row.get("graph"));
    var def = plan.nodes.get(node);
    boolean sim = (boolean) row.get("simulation");
    boolean unsafe = !sim && Catalog.unsafe(Plan.type(def), def.get("config"));
    long fence = (long) row.get("token");
    UUID tenant = (UUID) row.get("owner");
    // A fresh snapshot under the tenant lock closes the simultaneous-claim race.
    if (
      db.queryForObject(
        """
        select count(*) from execution_jobs busy join workflow_executions x on x.id=busy.run
        join workflows f on f.id=x.workflow where f.owner=? and busy.lease>clock_timestamp()
        """,
        Integer.class,
        tenant
      ) >= ownerSlots
    ) return null;
    int attempt = (int) row.get("attempt") + 1;
    if (row.get("lease") != null) {
      db.update(
        "update node_execution_attempts set finished=now(),status='EXPIRED' where run=? and node=? and finished is null",
        run,
        node
      );
      if (unsafe && row.get("dispatched_at") != null) {
        review(run, node);
        return null;
      }
      // Repeatedly lost reads and pre-dispatch crashes have no uncertain side effect.
      // Bound recovery without asking an operator to invent a confirmed result.
      if (attempt > 5) {
        String reason = "Lease recovery limit exceeded";
        db.update(
          "delete from execution_jobs where run=? and node=?",
          run,
          node
        );
        db.update(
          "update node_executions set status='FAILED',route='error',error=?,output=jsonb_build_object('error',?::text),finished=now() where run=? and node=?",
          reason,
          reason,
          run,
          node
        );
        db.update(
          "insert into dead_letter_jobs(run,node,error) values(?,?,?)",
          run,
          node,
          reason
        );
        runs.event(run, node, "FAILED");
        advance(run, plan, sim, "RUNNING");
        return null;
      }
    }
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
      """
      with claimed as (
        update execution_jobs set worker=?,lease=clock_timestamp()+?*interval '1 second',
          dispatched_at=null,fence=?,attempt=? where run=? and node=?
      ), active as (
        update workflow_executions set status='RUNNING' where id=? and status<>'RUNNING'
      ), attempt as (
        insert into node_execution_attempts(run,node,attempt,status,worker,fence)
        values(?,?,?,'RUNNING',?,?)
      ), started as (
        update node_executions set status='RUNNING',input=?::jsonb,started=now(),finished=null,error=null
        where run=? and node=? returning run,node
      )
      insert into execution_events(run,node,status)
      select run,null,'RUNNING' from started union all select run,node,'RUNNING' from started
      """,
      worker,
      leaseSeconds,
      fence,
      attempt,
      run,
      node,
      run,
      run,
      node,
      attempt,
      worker,
      fence,
      input.toString(),
      run,
      node
    );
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
    runs.event(run, null, "NEEDS_REVIEW");
  }

  @Transactional
  public boolean beginWrite(Job job) {
    String status = db.queryForObject(
      "select status from workflow_executions where id=? for update",
      String.class,
      job.run
    );
    if (!"RUNNING".equals(status)) {
      db.update(
        "update execution_jobs set lease=clock_timestamp()-interval '1 second' where run=? and node=? and worker=? and fence=? and dispatched_at is null",
        job.run,
        job.node,
        job.worker,
        job.fence
      );
      return false;
    }
    return (
      db.update(
        """
        update execution_jobs set dispatched_at=clock_timestamp()
        where run=? and node=? and worker=? and fence=? and lease>clock_timestamp() and dispatched_at is null
        """,
        job.run,
        job.node,
        job.worker,
        job.fence
      ) == 1
    );
  }

  public void heartbeat(Job job) {
    db.update(
      """
      update execution_jobs set lease=clock_timestamp()+?*interval '1 second'
      where worker=? and run=? and node=? and fence=? and lease>clock_timestamp()
      and exists(select from node_execution_attempts a where a.fence=execution_jobs.fence and a.finished is null and a.started>clock_timestamp()-interval '2 minutes')
      """,
      leaseSeconds,
      job.worker,
      job.run,
      job.node,
      job.fence
    );
  }

  // If a worker disappeared during drain, finish the control request after lease expiry.
  @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 1000)
  @Transactional
  public void settleControls() {
    for (var row : db.queryForList(
      """
      select id,status from workflow_executions e where status in ('PAUSING','CANCEL_REQUESTED')
      and not exists(select 1 from execution_jobs j where j.run=e.id and j.lease>now())
      limit 16 for update skip locked
      """
    )) {
      UUID run = (UUID) row.get("id");
      if ("PAUSING".equals(row.get("status"))) {
        db.update(
          "update workflow_executions set status='PAUSED' where id=?",
          run
        );
        runs.event(run, null, "PAUSED");
      } else cancelOutstanding(run);
    }
  }

  public void cancelOutstanding(UUID run) {
    var unknown = db.queryForList(
      "select node from execution_jobs where run=? and dispatched_at is not null for update",
      String.class,
      run
    );
    db.update(
      "update node_execution_attempts set status=case when node in (select node from execution_jobs where run=? and dispatched_at is not null) then 'NEEDS_REVIEW' else 'CANCELLED' end,finished=now() where run=? and finished is null",
      run,
      run
    );
    for (var node : unknown) review(run, node);
    db.update("delete from execution_jobs where run=?", run);
    db.update(
      "update node_executions set status='CANCELLED',finished=now() where run=? and status in ('RUNNING','READY','PENDING','RETRY_WAIT')",
      run
    );
    if (
      unknown.isEmpty() &&
      db.queryForObject(
        "select count(*) from node_executions where run=? and status='NEEDS_REVIEW'",
        Integer.class,
        run
      ) == 0
    ) {
      db.update(
        "update workflow_executions set status='CANCELLED',finished=now() where id=?",
        run
      );
      runs.event(run, null, "CANCELLED");
    }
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
    if (error == null && !uncertain && retrySeconds == 0) {
      // Lock the run before checking the lease. Each dependent write consumes
      // the fenced deletion, so a late worker cannot emit even a log entry.
      var committed = db.queryForList(
        """
        /* successful checkpoint */
        with locked as materialized (
          select id,status from workflow_executions where id=? for update
        ), owned as (
          delete from execution_jobs j using locked l
          where j.run=l.id and j.node=? and j.worker=? and j.fence=? and j.lease>clock_timestamp()
          returning j.run,j.node,j.fence,l.status
        ), completed as (
          update node_execution_attempts a set status='SUCCEEDED',finished=now()
          from owned o where a.fence=o.fence and a.finished is null
        ), saved as (
          update node_executions n set status='SUCCEEDED',output=?::jsonb,route=?,error=null,finished=now()
          from owned o where n.run=o.run and n.node=o.node
        ), logged as (
          insert into execution_logs(run,node,message) select run,node,'SUCCEEDED' from owned
        ), emitted as (
          insert into execution_events(run,node,status) select run,node,'SUCCEEDED' from owned
        ) select status from owned
        """,
        String.class,
        run,
        node,
        j.worker,
        j.fence,
        result.output().toString(),
        result.route()
      );
      if (
        !committed.isEmpty() && !"CANCEL_REQUESTED".equals(committed.getFirst())
      ) advance(run, j.plan, j.simulation, committed.getFirst());
      return;
    }
    String status = db.queryForObject(
      "select status from workflow_executions where id=? for update",
      String.class,
      run
    );
    if (
      db.update(
        "update execution_jobs set lease=null,worker=null where run=? and node=? and fence=? and lease>clock_timestamp() and worker=?",
        run,
        node,
        j.fence,
        j.worker
      ) != 1
    ) return;
    if (status.equals("CANCEL_REQUESTED")) retrySeconds = 0;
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
      if (status.equals("CANCEL_REQUESTED")) {
        db.update(
          "update node_executions set error='Outcome uncertain' where run=? and node=?",
          run,
          node
        );
        return;
      }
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
    if (!status.equals("CANCEL_REQUESTED")) advance(
      run,
      j.plan,
      j.simulation,
      status
    );
  }

  public void advance(UUID run, Plan plan, boolean simulation, String status) {
    if ("PAUSING".equals(status) || "NEEDS_REVIEW".equals(status)) return;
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
    if (
      Set.of("NEEDS_REVIEW", "PAUSED", "PAUSING", "CANCEL_REQUESTED").contains(
        status
      )
    ) return;
    boolean timed = state
      .entrySet()
      .stream()
      .anyMatch(
        e ->
          e.getValue().status().equals("RETRY_WAIT") ||
          (e.getValue().status().equals("READY") &&
            Plan.type(plan.nodes.get(e.getKey())).equals("DELAY"))
      );
    if (
      timed &&
      state
        .values()
        .stream()
        .noneMatch(s -> s.status().equals("RUNNING"))
    ) db.update(
      "update workflow_executions set status='WAITING' where id=? and exists(select from execution_jobs where run=? and due>now())",
      run,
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
      var duration = db.queryForObject(
        """
        with done as (
          update workflow_executions set status=?,finished=now() where id=?
          returning id,status,(extract(epoch from (finished-created))*1000)::bigint as ms
        ), event as (
          insert into execution_events(run,status) select id,status from done
        ) select ms from done
        """,
        Long.class,
        terminal,
        run
      );
      metrics
        .timer("forge.execution.duration", "status", terminal)
        .record(duration, java.util.concurrent.TimeUnit.MILLISECONDS);
    }
  }
}
