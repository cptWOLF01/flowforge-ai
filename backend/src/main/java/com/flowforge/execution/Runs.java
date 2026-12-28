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
    db.queryForObject(
      "select id from users where id=? for update",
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
    check(
      db.queryForObject(
        "select count(*) from workflow_executions e join workflows w on e.workflow=w.id where w.owner=? and e.finished is null",
        Integer.class,
        user
      ) < 125,
      "Run quota exceeded"
    );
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
    UUID run = db.queryForObject(
      "insert into workflow_executions(workflow,version,sample,simulation) values(?,?,?::jsonb,?) returning id",
      UUID.class,
      workflow,
      version,
      sample.toString(),
      simulation
    );
    if (key != null) db.update(
      "insert into idempotency_records values(?,?,?,now())",
      workflow,
      key,
      run
    );
    for (String id : plan.order)
      db.update("insert into node_executions(run,node) values(?,?)", run, id);
    event(run, null, "QUEUED");
    ready(run, plan.trigger, 0);
    return run;
  }

  public void ready(UUID run, String node, int delay) {
    db.update(
      "update node_executions set status='READY' where run=? and node=?",
      run,
      node
    );
    db.update(
      "insert into execution_jobs(run,node,due) values(?,?,now()+?*interval '1 second')",
      run,
      node,
      delay
    );
    event(run, node, "READY");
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
