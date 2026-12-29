package com.flowforge.config;

import java.nio.file.*;
import java.util.List;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration
@Profile("production")
public class Production {

  public Production(
    Environment env,
    org.springframework.jdbc.core.JdbcTemplate db
  ) {
    if (
      db.queryForObject(
        """
        select rolsuper or rolcreaterole or rolcreatedb or rolbypassrls or rolreplication
          or has_schema_privilege('public','CREATE') or has_table_privilege('audit_logs','DELETE')
          or has_table_privilege('audit_logs','UPDATE,TRUNCATE')
          or has_table_privilege('review_decisions','UPDATE,DELETE,TRUNCATE')
          or has_table_privilege('user_roles','UPDATE,DELETE,TRUNCATE')
          or not row_security_active('user_roles')
          or has_table_privilege('flyway_schema_history','INSERT,UPDATE,DELETE,TRUNCATE')
          or has_table_privilege('workflow_versions','DELETE,TRUNCATE')
          or has_table_privilege('workflow_versions','UPDATE')
        from pg_roles where rolname=current_user
        """,
        Boolean.class
      )
    ) throw new IllegalStateException(
      "Production requires a restricted database role"
    );
    if (
      env.matchesProfiles("demo") ||
      !env.getProperty("SECURE_COOKIES", Boolean.class, true)
    ) throw new IllegalStateException(
      "Production forbids demo services and insecure cookies"
    );
    for (String name : List.of("MASTER_KEY", "DB_PASSWORD", "METRICS_TOKEN")) {
      try {
        var path = Path.of("/run/forge", name);
        if (
          Files.isRegularFile(path) &&
          !Files.isWritable(path) &&
          Files.readString(path)
            .strip()
            .equals(env.getRequiredProperty(name).strip()) &&
          env.getRequiredProperty(name).strip().length() >= 24
        ) continue;
      } catch (java.io.IOException ignored) {}
      throw new IllegalStateException(
        "Missing, overridden or writable production secret file: " + name
      );
    }
  }
}
