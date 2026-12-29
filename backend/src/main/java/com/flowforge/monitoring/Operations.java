package com.flowforge.monitoring;

import static com.flowforge.common.Data.*;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;

@Component
public class Operations {

  final JdbcTemplate db;
  final int days;

  public Operations(
    JdbcTemplate db,
    MeterRegistry registry,
    @Value("${RETENTION_DAYS:30}") int days
  ) {
    this.db = db;
    this.days = Math.max(1, days);
    gauge(
      registry,
      "oldest.seconds",
      "select coalesce(extract(epoch from now()-min(due)),0) from execution_jobs j join workflow_executions e on e.id=j.run where e.status in ('QUEUED','RUNNING','WAITING') and due<=now() and (lease is null or lease<now())"
    );
    gauge(
      registry,
      "runs.review",
      "select count(*) from workflow_executions where status='NEEDS_REVIEW'"
    );
    gauge(
      registry,
      "workers.busy",
      "select count(distinct worker) from execution_jobs where lease>now()"
    );
    gauge(registry, "jobs.failed", "select count(*) from dead_letter_jobs");
    gauge(
      registry,
      "jobs.retrying",
      "select count(*) from execution_jobs where attempt>0 and lease is null"
    );
  }

  void gauge(MeterRegistry registry, String name, String query) {
    registry.gauge("forge." + name, db, x ->
      x.queryForObject(query, Double.class)
    );
  }

  @Scheduled(cron = "0 17 2 * * ?", zone = "UTC")
  @Transactional
  public void clean() {
    db.update("delete from refresh_tokens where renewable<now()");
    for (String table : List.of(
      "execution_events",
      "execution_logs",
      "webhook_deliveries",
      "idempotency_records"
    ))
      db.update(
        "delete from " + table + " where created<now()-?*interval '1 day'",
        days
      );
  }
}
