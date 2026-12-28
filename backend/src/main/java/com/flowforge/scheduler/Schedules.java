package com.flowforge.scheduler;

import static com.flowforge.common.Data.*;

import com.fasterxml.jackson.databind.node.*;
import com.flowforge.execution.Runs;
import java.util.*;
import org.quartz.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.*;

@Component
@Profile({ "api", "all" })
public class Schedules {

  final Scheduler scheduler;
  final JdbcTemplate db;

  Schedules(Scheduler scheduler, JdbcTemplate db) {
    this.scheduler = scheduler;
    this.db = db;
  }

  @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 5000)
  public void reconcile() throws SchedulerException {
    var old = new HashSet<>(
      scheduler.getJobKeys(
        org.quartz.impl.matchers.GroupMatcher.jobGroupEquals("forge")
      )
    );
    for (var row : db.queryForList("select * from workflow_schedules")) {
      String id = row.get("workflow").toString();
      var key = new JobKey(id, "forge");
      old.remove(key);
      String spec =
        row.get("cron") + " " + row.get("zone") + " " + row.get("misfire");
      var existing = scheduler.getJobDetail(key);
      if (existing != null && existing.getDescription().equals(spec)) continue;
      var schedule = CronScheduleBuilder.cronSchedule(
        (String) row.get("cron")
      ).inTimeZone(TimeZone.getTimeZone((String) row.get("zone")));
      if (
        "FIRE_ONCE".equals(row.get("misfire"))
      ) schedule.withMisfireHandlingInstructionFireAndProceed();
      else schedule.withMisfireHandlingInstructionDoNothing();
      var job = JobBuilder.newJob(Fire.class)
        .withIdentity(key)
        .withDescription(spec)
        .requestRecovery()
        .build();
      scheduler.scheduleJob(
        job,
        Set.of(
          TriggerBuilder.newTrigger()
            .withIdentity(id, "forge")
            .withSchedule(schedule)
            .forJob(job)
            .build()
        ),
        true
      );
    }
    for (var key : old) scheduler.deleteJob(key);
  }

  public static class Fire implements Job {

    @org.springframework.beans.factory.annotation.Autowired
    JdbcTemplate db;

    @org.springframework.beans.factory.annotation.Autowired
    Runs runs;

    public void execute(JobExecutionContext ctx) {
      UUID id = UUID.fromString(ctx.getJobDetail().getKey().getName());
      for (var w : db.queryForList(
        "select owner,published from workflows join workflow_schedules on workflow=id where id=? and status='ACTIVE'",
        id
      )) {
        long instant = ctx.getScheduledFireTime().getTime();
        runs.start(
          (UUID) w.get("owner"),
          id,
          (int) w.get("published"),
          JSON.createObjectNode().put("scheduled", instant),
          false,
          "cron:" + instant
        );
      }
    }
  }
}
