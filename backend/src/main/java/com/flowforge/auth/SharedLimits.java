package com.flowforge.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class SharedLimits {

  private final JdbcTemplate db;

  public SharedLimits(JdbcTemplate db) {
    this.db = db;
  }

  // Called before controller transactions. A rejected login still counts.
  public boolean allow(String group, String subject, int limit) {
    return (
      db.update(
        """
        insert into request_limits(scope,bucket,hits)
        values (?,floor(extract(epoch from clock_timestamp())/60)::bigint,1)
        on conflict(scope) do update
          set hits=case when request_limits.bucket < excluded.bucket then 1 else request_limits.hits+1 end,
              bucket=greatest(request_limits.bucket,excluded.bucket)
          where request_limits.bucket < excluded.bucket or request_limits.hits < ?
        """,
        group + ":" + Security.hash(subject),
        limit
      ) == 1
    );
  }

  @Scheduled(fixedDelay = 600000)
  public void expire() {
    db.update(
      "delete from request_limits where bucket < floor(extract(epoch from now())/60)-2"
    );
  }
}
