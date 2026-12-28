package com.flowforge;

import static com.flowforge.common.Data.*;
import static org.junit.jupiter.api.Assertions.*;

import com.flowforge.execution.Runs;
import com.flowforge.nodes.Registry;
import com.flowforge.worker.Queue;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@SpringBootTest
@ActiveProfiles({ "api", "demo" })
@Testcontainers
@org.springframework.test.annotation.DirtiesContext
class RecoveryTest {

  @Container
  static PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
    "postgres:17-alpine"
  );

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", pg::getJdbcUrl);
    r.add("spring.datasource.username", pg::getUsername);
    r.add("spring.datasource.password", pg::getPassword);
    r.add("MASTER_KEY", () -> Base64.getEncoder().encodeToString(new byte[32]));
  }

  @Autowired
  Queue queue;

  @Autowired
  Runs runs;

  @Autowired
  JdbcTemplate db;

  UUID start(String method) {
    String g = """
    {"name":"Recovery","schemaVersion":1,"nodes":[{"id":"t","type":"MANUAL_TRIGGER","config":{}},{"id":"a","type":"HTTP_REQUEST","config":{"method":"%s","url":"http://mock:8080/jobs"}}],"edges":[{"source":"t","target":"a"}]}
    """.formatted(method);
    UUID user = db.queryForObject(
      "insert into users(email,password) values(?,'unused') returning id",
      UUID.class,
      UUID.randomUUID().toString()
    );
    UUID w = db.queryForObject(
      "insert into workflows(owner,draft) values(?,?::jsonb) returning id",
      UUID.class,
      user,
      g
    );
    db.update(
      "insert into workflow_versions(workflow,version,definition) values(?,1,?::jsonb)",
      w,
      g
    );
    return runs.start(user, w, 1, json("{}"), false, null);
  }

  void expire(UUID id) {
    db.update(
      "update execution_jobs set lease=now()-interval '1 second' where run=?",
      id
    );
  }

  String status(UUID id) {
    return db.queryForObject(
      "select status from workflow_executions where id=?",
      String.class,
      id
    );
  }

  void finish(Queue.Job job) {
    queue.finish(
      job,
      new Registry.Result(json("{}"), "success"),
      null,
      0,
      false
    );
  }

  @Test
  void twoWorkersAndStaleResult() throws Exception {
    UUID run = start("GET");
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var gate = new CyclicBarrier(2);
      var one = pool.submit(() -> {
        gate.await();
        return queue.claim("one");
      });
      var two = pool.submit(() -> {
        gate.await();
        return queue.claim("two");
      });
      var first = one.get();
      var second = two.get();
      assertTrue((first == null) ^ (second == null));
      var original = first == null ? second : first;
      expire(run);
      var replacement = queue.claim("third");
      assertTrue(replacement.fence() > original.fence());
      finish(original);
      assertNull(queue.claim("late"));
      finish(replacement);
      var action = queue.claim("fourth");
      assertEquals("a", action.node());
      expire(run);
      var retry = queue.claim("fifth");
      finish(retry);
      finish(action);
      assertEquals("SUCCEEDED", status(run));
      assertEquals(
        2,
        db.queryForObject(
          "select count(*) from node_executions where run=?",
          Integer.class,
          run
        )
      );
    }
  }

  @Test
  void failedCheckpointRollsBackBeforeReclaim() {
    UUID run = start("GET");
    var first = queue.claim("one");
    db.execute(
      "create function fail_checkpoint() returns trigger language plpgsql as $$ begin raise exception 'test fault'; end $$"
    );
    db.execute(
      "create trigger fault before insert on execution_logs for each row execute function fail_checkpoint()"
    );
    try {
      assertThrows(org.springframework.dao.DataAccessException.class, () ->
        finish(first)
      );
      assertEquals(
        "RUNNING",
        db.queryForObject(
          "select status from node_executions where run=? and node='t'",
          String.class,
          run
        )
      );
      assertEquals(
        1,
        db.queryForObject(
          "select count(*) from execution_jobs where run=?",
          Integer.class,
          run
        )
      );
    } finally {
      db.execute("drop trigger fault on execution_logs");
      db.execute("drop function fail_checkpoint()");
    }
    expire(run);
    finish(queue.claim("reclaim"));
    finish(queue.claim("last"));
    assertEquals("SUCCEEDED", status(run));
  }

  @Test
  void uncertainPostNeverResent() {
    UUID run = start("POST");
    finish(queue.claim("first"));
    var mutation = queue.claim("second");
    expire(run);
    assertNull(queue.claim("replacement"));
    finish(mutation);
    assertEquals("NEEDS_REVIEW", status(run));
    assertNull(queue.claim("third"));
  }
}
