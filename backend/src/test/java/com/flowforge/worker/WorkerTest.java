package com.flowforge.worker;

import static com.flowforge.common.Data.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.flowforge.connectors.Connectors.RemoteError;
import com.flowforge.graph.Plan;
import com.flowforge.nodes.Registry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class WorkerTest {

  void failure(
    Exception problem,
    boolean unsafe,
    int attempt,
    int minimumDelay,
    boolean review
  ) throws Exception {
    var queue = mock(JobTransport.class);
    var registry = mock(Registry.class);
    var worker = new Worker(
      queue,
      registry,
      new SimpleMeterRegistry(),
      mock(JdbcTemplate.class)
    );
    var plan = new Plan(
      json(
        """
        {"schemaVersion":1,"name":"Errors","nodes":[{"id":"start","type":"MANUAL_TRIGGER","config":{}},{"id":"read","type":"HTTP_REQUEST","config":{"url":"https://example.org","method":"GET"}}],"edges":[{"source":"start","target":"read"}]}
        """
      )
    );
    var job = new Queue.Job(
      "worker",
      UUID.randomUUID(),
      "read",
      1,
      attempt,
      UUID.randomUUID(),
      plan,
      JSON.createObjectNode(),
      false,
      json("{}"),
      unsafe
    );
    when(queue.beginWrite(job)).thenReturn(true);
    when(registry.run(any(), any(), any(), eq(false), any())).thenThrow(
      problem
    );
    try {
      worker.process(job);
      verify(queue).finish(
        eq(job),
        isNull(),
        anyString(),
        intThat(i -> minimumDelay == 0 ? i == 0 : i >= minimumDelay),
        eq(review)
      );
    } finally {
      worker.shutdown();
    }
  }

  @Test
  void retryAfter() throws Exception {
    failure(new RemoteError(429, 9), false, 1, 9, false);
  }

  @Test
  void timeout() throws Exception {
    failure(new TimeoutException(), false, 1, 2, false);
  }

  @Test
  void uncertainWrite() throws Exception {
    failure(new TimeoutException(), true, 1, 0, true);
  }

  @Test
  void terminal() throws Exception {
    for (int status : new int[] { 400, 401, 403, 422 })
      failure(new RemoteError(status, 0), false, 1, 0, false);
    failure(new RemoteError(503, 0), false, 3, 0, false);
  }
}
