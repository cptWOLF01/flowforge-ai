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
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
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
  org.springframework.test.web.servlet.MockMvc mvc;

  @Autowired
  com.flowforge.auth.SharedLimits limits;

  @Autowired
  Queue queue;

  @Autowired
  com.flowforge.credentials.Vault vault;

  @Test
  void demoProfileRemainsVisibleThroughTransactionalVault() {
    assertTrue(vault.isDemo());
  }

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
  void concurrentCheckpointsProduceExactlyOneSuccessAndOneChild() throws Exception {
    UUID run = start("GET");
    var original = queue.claim("worker");
    var gate = new CyclicBarrier(6);
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var attempts = new ArrayList<Future<Boolean>>();
      for (int i = 0; i < 6; i++) attempts.add(
        pool.submit(() -> {
          gate.await(10, TimeUnit.SECONDS);
          finish(original);
          return true;
        })
      );
      for (var attempt : attempts)
        assertTrue(attempt.get(15, TimeUnit.SECONDS));
    }
    for (String table : List.of(
      "execution_events",
      "execution_logs",
      "node_execution_attempts"
    )) {
      String column = table.equals("execution_logs") ? "message" : "status";
      assertEquals(
        1,
        db.queryForObject(
          "select count(*) from " +
            table +
            " where run=? and node='t' and " +
            column +
            "='SUCCEEDED'",
          Integer.class,
          run
        )
      );
    }
    var child = queue.claim("other");
    assertEquals("a", child.node());
    assertNull(queue.claim("late"));
    finish(child);
    assertEquals("SUCCEEDED", status(run));
  }

  @Test
  @org.springframework.transaction.annotation.Transactional
  void quotaRejectsWithoutPartialRowsButStillHonorsReplay() {
    UUID first = start("GET");
    UUID workflow = db.queryForObject(
      "select workflow from workflow_executions where id=?",
      UUID.class,
      first
    );
    UUID user = db.queryForObject(
      "select owner from workflows where id=?",
      UUID.class,
      workflow
    );
    UUID keyed = runs.start(user, workflow, 1, json("{}"), false, "existing");
    db.update(
      "insert into workflow_executions(workflow,version,sample,simulation) select ?,1,'{}',true from generate_series(1,123)",
      workflow
    );
    assertEquals(
      keyed,
      runs.start(user, workflow, 1, json("{}"), false, "existing")
    );
    assertThrows(IllegalArgumentException.class, () ->
      runs.start(user, workflow, 1, json("{}"), false, "overflow")
    );
    assertEquals(
      125,
      db.queryForObject(
        "select count(*) from workflow_executions where workflow=?",
        Integer.class,
        workflow
      )
    );
    assertEquals(
      2,
      db.queryForObject(
        "select count(*) from execution_jobs j join workflow_executions e on e.id=j.run where e.workflow=?",
        Integer.class,
        workflow
      )
    );
    assertEquals(
      1,
      db.queryForObject(
        "select count(*) from idempotency_records where workflow=?",
        Integer.class,
        workflow
      )
    );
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
  void concurrentRequestsShareOneBudget() throws Exception {
    String key = UUID.randomUUID().toString();
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var pending = new ArrayList<Future<Boolean>>();
      for (int i = 0; i < 20; i++) pending.add(
        pool.submit(() -> limits.allow("test", key, 6))
      );
      int accepted = 0;
      for (var r : pending) if (r.get()) accepted++;
      assertEquals(6, accepted);
      assertTrue(limits.allow("test", key + "other", 6));
    }
  }

  @Test
  void crashBeforeWriteAndExpiredHeartbeat() {
    UUID run = start("POST");
    finish(queue.claim("trigger"));
    var before = queue.claim("same");
    expire(run);
    queue.heartbeat(before);
    assertFalse(queue.beginWrite(before));
    var after = queue.claim("same");
    assertTrue(after.fence() > before.fence());
    assertTrue(queue.beginWrite(after));
    finish(before);
    assertEquals("RUNNING", status(run));
    finish(after);
    assertEquals("SUCCEEDED", status(run));
  }

  @Test
  void confirmedAbsentCanRetryExactlyOnce() throws Exception {
    UUID run = start("POST");
    finish(queue.claim("trigger"));
    var first = queue.claim("same");
    assertTrue(queue.beginWrite(first));
    queue.finish(first, null, "Timeout", 0, true);
    assertEquals("NEEDS_REVIEW", status(run));
    var raw = UUID.randomUUID().toString();
    String hash = HexFormat.of().formatHex(
      java.security.MessageDigest.getInstance("SHA-256").digest(
        raw.getBytes(java.nio.charset.StandardCharsets.UTF_8)
      )
    );
    db.update(
      "insert into refresh_tokens values(?,?,?,now()+interval '5 minutes',now()+interval '10 minutes')",
      hash,
      hash,
      first.user()
    );
    db.update("insert into user_roles values(?,'USER')", first.user());
    Long id = db.queryForObject(
      "select id from node_execution_attempts where fence=?",
      Long.class,
      first.fence()
    );
    String decision = JSON.createObjectNode()
      .put("decision", "NOT_APPLIED")
      .put("attemptId", id)
      .toString();
    for (int expected : new int[] { 200, 400 }) {
      mvc
        .perform(
          org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
            "/api/v1/executions/" + run + "/review/a"
          )
            .header("X-Forge", "1")
            .cookie(new jakarta.servlet.http.Cookie("access", raw))
            .contentType("application/json")
            .content(decision)
        )
        .andExpect(
          org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().is(
            expected
          )
        );
    }
    var retry = queue.claim("same");
    assertTrue(retry.fence() > first.fence());
    finish(first);
    assertTrue(queue.beginWrite(retry));
    finish(retry);
    assertEquals("SUCCEEDED", status(run));
    assertEquals(
      1,
      db.queryForObject(
        "select count(*) from review_decisions where attempt=?",
        Integer.class,
        id
      )
    );
  }

  @Test
  void repeatedReadCrashesStopWithoutInventingAnUncertainWrite() {
    UUID run = start("GET");
    finish(queue.claim("trigger"));
    for (int i = 1; i <= 5; i++) {
      var read = queue.claim("worker-" + i);
      assertEquals(i, read.attempt());
      expire(run);
    }
    assertNull(queue.claim("replacement"));
    assertEquals("FAILED", status(run));
    assertEquals(
      1,
      db.queryForObject(
        "select count(*) from dead_letter_jobs where run=?",
        Integer.class,
        run
      )
    );
    assertNull(queue.claim("idle"));
  }

  @Test
  void uncertainPostNeverResent() {
    UUID run = start("POST");
    finish(queue.claim("first"));
    var mutation = queue.claim("second");
    assertTrue(queue.beginWrite(mutation));
    assertFalse(queue.beginWrite(mutation));
    expire(run);
    assertNull(queue.claim("replacement"));
    finish(mutation);
    assertEquals("NEEDS_REVIEW", status(run));
    assertNull(queue.claim("third"));
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans = { true, false })
  void cancellationPreservesUnconfirmedWriteForReview(
    boolean paused
  ) throws Exception {
    UUID run = start("POST");
    finish(queue.claim("trigger"));
    var write = queue.claim("sending");
    assertTrue(queue.beginWrite(write));
    String raw = UUID.randomUUID().toString();
    String hash = com.flowforge.auth.Security.hash(raw);
    db.update(
      "insert into refresh_tokens values(?,?,?,now()+interval '5 minutes',now()+interval '10 minutes')",
      hash,
      hash,
      write.user()
    );
    db.update("insert into user_roles values(?,'USER')", write.user());
    var cookie = new jakarta.servlet.http.Cookie("access", raw);
    String path = "/api/v1/executions/" + run;
    if (paused) {
      mvc
        .perform(
          org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
            path + "/pause"
          )
            .header("X-Forge", "1")
            .cookie(cookie)
        )
        .andExpect(
          org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()
        );
      expire(run);
      queue.settleControls();
      assertEquals("PAUSED", status(run));
    }
    mvc
      .perform(
        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
          path + "/cancel"
        )
          .header("X-Forge", "1")
          .cookie(cookie)
      )
      .andExpect(
        org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()
      );
    if (!paused) {
      assertEquals("CANCEL_REQUESTED", status(run));
      queue.finish(write, null, "Timeout", 0, true);
    }
    queue.settleControls();
    assertEquals("NEEDS_REVIEW", status(run));
    long attempt = db.queryForObject(
      "select id from node_execution_attempts where fence=?",
      Long.class,
      write.fence()
    );
    mvc
      .perform(
        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
          path + "/review/a"
        )
          .header("X-Forge", "1")
          .cookie(cookie)
          .contentType("application/json")
          .content(
            JSON.createObjectNode()
              .put("decision", "NOT_APPLIED")
              .put("attemptId", attempt)
              .toString()
          )
      )
      .andExpect(
        org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()
      );
    assertEquals("CANCELLED", status(run));
    assertNull(queue.claim("other"));
  }
}
