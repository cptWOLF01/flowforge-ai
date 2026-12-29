package com.flowforge.worker;

import static com.flowforge.common.Data.*;

import com.flowforge.connectors.Connectors.RemoteError;
import com.flowforge.nodes.Registry;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.*;

@Component
@Profile({ "worker", "all" })
public class Worker {

  final JobTransport queue;
  final io.micrometer.core.instrument.MeterRegistry metrics;
  final Registry registry;
  final String id = UUID.randomUUID().toString();
  final Semaphore slots = new Semaphore(12);
  final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
  final ConcurrentMap<Long, Queue.Job> active = new ConcurrentHashMap<>();
  volatile boolean stopping;

  Worker(
    JobTransport queue,
    Registry registry,
    io.micrometer.core.instrument.MeterRegistry metrics,
    JdbcTemplate db
  ) {
    this.queue = queue;
    this.metrics = metrics;
    this.registry = registry;
    metrics.gauge("forge.queue.depth", db, d ->
      d.queryForObject("select count(*) from execution_jobs", Long.class)
    );
  }

  @Scheduled(fixedDelayString = "${POLL_MS:12}")
  void poll() {
    // Bound each poll so sustained traffic cannot starve scheduled renewals.
    for (int i = 0; i < 12 && !stopping && slots.tryAcquire(); i++) {
      boolean dispatched = false;
      try {
        var job = queue.claim(id);
        if (job == null) return;
        threads.submit(() -> {
          try {
            active.put(job.fence(), job);
            process(job);
          } catch (RuntimeException failure) {
            metrics.counter("forge.attempt.interrupted").increment();
            org.slf4j.LoggerFactory.getLogger(Worker.class)
              .atWarn()
              .addKeyValue("execution", job.run())
              .addKeyValue("node", job.node())
              .addKeyValue("worker", id)
              .addKeyValue("failure", failure.getClass().getSimpleName())
              .log(
                "Attempt interrupted. Lease recovery will determine the next action"
              );
          } finally {
            active.remove(job.fence());
            slots.release();
          }
        });
        dispatched = true;
      } finally {
        if (!dispatched) slots.release();
      }
    }
  }

  @Scheduled(fixedDelayString = "${HEARTBEAT_MS:10000}")
  void heartbeat() {
    for (var job : active.values()) {
      try {
        queue.heartbeat(job);
      } catch (org.springframework.dao.DataAccessException e) {
        metrics.counter("forge.lease.renewal.errors").increment();
      }
    }
  }

  void process(Queue.Job job) {
    long started = System.nanoTime();
    var node = job.plan().nodes.get(job.node());
    var c = node.path("config");
    Registry.Result result = null;
    String error = null;
    int delay = 0;
    boolean uncertain = false;
    if (job.unsafe() && !queue.beginWrite(job)) return;
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var future = executor.submit(() ->
        registry.run(
          job.user(),
          node,
          job.context(),
          job.simulation(),
          job.mocks()
        )
      );
      try {
        result = future.get(25, TimeUnit.SECONDS);
        check(
          result.output() != null &&
            result.output().toString().length() < 262144,
          "Output too large"
        );
      } catch (Exception e) {
        future.cancel(true);
        result = null;
        Throwable cause = e instanceof ExecutionException ? e.getCause() : e;
        RemoteError remote = cause instanceof RemoteError r ? r : null;
        int code = remote == null ? 0 : remote.code;
        boolean transientError =
          code == 429 ||
          code >= 500 ||
          cause instanceof TimeoutException ||
          cause instanceof java.io.IOException ||
          cause instanceof
            org.springframework.web.client.ResourceAccessException;
        uncertain = job.unsafe() && (code == 0 || code >= 500);
        error =
          remote != null
            ? "HTTP " + code
            : cause instanceof IllegalArgumentException &&
                cause.getMessage() != null &&
                cause
                  .getMessage()
                  .matches("(Missing (mock for |field )|Validation failed).*")
              ? cause.getMessage()
              : "Node failed · " + cause.getClass().getSimpleName();
        if (
          !job.unsafe() &&
          transientError &&
          job.attempt() < Math.clamp(c.path("maxAttempts").asInt(3), 1, 5)
        ) delay = Math.max(
          remote == null ? 0 : remote.delay,
          (1 << job.attempt()) + ThreadLocalRandom.current().nextInt(3)
        );
      }
    }
    queue.finish(job, result, error, delay, uncertain);
    metrics
      .timer("forge.node.duration", "type", node.path("type").asText())
      .record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
    if (delay > 0) metrics.counter("forge.retries").increment();
    org.slf4j.LoggerFactory.getLogger(Worker.class)
      .atInfo()
      .addKeyValue("execution", job.run())
      .addKeyValue("node", job.node())
      .addKeyValue("worker", id)
      .addKeyValue("attempt", job.attempt())
      .addKeyValue("durationMs", (System.nanoTime() - started) / 1000000)
      .addKeyValue(
        "status",
        uncertain
          ? "REVIEW"
          : delay > 0
            ? "RETRY"
            : error == null
              ? "SUCCESS"
              : "FAILED"
      )
      .log("Node attempt completed");
  }

  @jakarta.annotation.PreDestroy
  void shutdown() {
    stopping = true;
    threads.close();
  }
}
