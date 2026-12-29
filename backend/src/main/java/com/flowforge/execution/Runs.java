package com.flowforge.execution;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.*;
import com.flowforge.credentials.Vault;
import com.flowforge.graph.Plan;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Runs {

  final JdbcTemplate db;
  final Vault vault;

  public Runs(JdbcTemplate db, Vault vault) {
    this.db = db;
    this.vault = vault;
  }

  @Transactional
  public UUID start(
    UUID user,
    UUID workflow,
    int version,
    JsonNode sample,
    boolean simulation,
    String key
  ) {
    // A replay may refer to a version whose credentials have since rotated or gone away.
    if (key != null) {
      var existing = db.queryForList(
        "select r.run from idempotency_records r join workflows w on w.id=r.workflow where r.workflow=? and r.token=? and w.owner=?",
        UUID.class,
        workflow,
        key,
        user
      );
      if (!existing.isEmpty()) return existing.getFirst();
    }
    // Validate immutable versions before entering the per-owner admission section.
    var graph = json(
      db.queryForObject(
        "select definition::text from workflow_versions join workflows on workflow=id where id=? and version=? and owner=?",
        String.class,
        workflow,
        version,
        user
      )
    );
    Plan plan = vault.validate(user, graph, simulation);
    db.queryForObject(
      "select id from users where id=? for no key update",
      UUID.class,
      user
    );
    if (key != null) {
      var prior = db.queryForList(
        "select run from idempotency_records where workflow=? and token=?",
        UUID.class,
        workflow,
        key
      );
      if (!prior.isEmpty()) return prior.getFirst();
    }
    // This statement gets a fresh snapshot after the owner lock. No quota space
    // means no run and hence no rows in any of the dependent writes.
    var admitted = db.queryForList(
      """
      with admitted as (
        insert into workflow_executions(workflow,version,sample,simulation)
        select ?,?,?::jsonb,? where (
          select count(*) from workflow_executions e join workflows w on e.workflow=w.id
          where w.owner=? and e.finished is null
        ) < 125 returning id
      ), nodes as (
        insert into node_executions(run,node,status)
        select admitted.id, name, case when name=? then 'READY' else 'PENDING' end
        from admitted cross join jsonb_array_elements_text(?::jsonb) as ids(name)
        returning run,node,status
      ), job as (
        insert into execution_jobs(run,node)
        select run,node from nodes where status='READY' returning run,node
      ), events as (
        insert into execution_events(run,node,status)
        select run,null,'QUEUED' from job union all select run,node,'READY' from job
      ) select run from job
      """,
      UUID.class,
      workflow,
      version,
      sample.toString(),
      simulation,
      user,
      plan.trigger,
      JSON.valueToTree(plan.order).toString()
    );
    check(!admitted.isEmpty(), "Run quota exceeded");
    UUID run = admitted.getFirst();
    if (key != null) db.update(
      "insert into idempotency_records values(?,?,?,now())",
      workflow,
      key,
      run
    );
    return run;
  }

  public void ready(UUID run, String node, int delay) {
    db.update(
      """
      with ready as (
        update node_executions set status='READY' where run=? and node=? returning run,node
      ), job as (
        insert into execution_jobs(run,node,due)
        select run,node,now()+?*interval '1 second' from ready returning run,node
      )
      insert into execution_events(run,node,status) select run,node,'READY' from job
      """,
      run,
      node,
      delay
    );
  }

  public void event(UUID run, String node, String status) {
    db.update(
      "insert into execution_events(run,node,status) values(?,?,?)",
      run,
      node,
      status
    );
  }
}
