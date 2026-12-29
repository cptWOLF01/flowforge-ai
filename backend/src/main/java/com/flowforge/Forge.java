package com.flowforge;

import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.*;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class Forge {

  public static void main(String[] args) {
    if (args.length == 1 && args[0].equals("--migrate-only")) {
      try {
        String password = java.nio.file.Files.readString(
          java.nio.file.Path.of("/run/migration/DB_PASSWORD")
        ).strip();
        org.flywaydb.core.Flyway.configure()
          .dataSource(System.getenv("DB_URL"), "forge", password)
          .load()
          .migrate();
        return;
      } catch (java.io.IOException e) {
        throw new IllegalStateException("Missing migration secret", e);
      }
    }
    SpringApplication.run(Forge.class, args);
  }
}
