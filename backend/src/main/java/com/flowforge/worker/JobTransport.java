package com.flowforge.worker;

import com.flowforge.nodes.Registry;

public interface JobTransport {
  Queue.Job claim(String worker);
  void heartbeat(String worker);
  void finish(
    Queue.Job job,
    Registry.Result result,
    String error,
    int retrySeconds,
    boolean uncertain
  );
}
