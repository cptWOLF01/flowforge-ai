# Capacity and scale

Each worker uses a 12-permit semaphore, virtual threads, a local circuit breaker per destination and a pool of 16 database connections. OWNER_SLOTS defaults to 12 concurrent leases per owner across workers. Set the same quota on all workers. The run quota caps unfinished runs at 125 per account.

Execution requests share a workflow read lock. Immutable plan validation precedes the owner lock. Admission rechecks the idempotency key and quota under that lock, then inserts the initial graph, job and events together. V7 indexes unfinished workflows and job priority with due time. The claim query filters saturated owners, locks a job and its execution with SKIP LOCKED, takes a transaction-scoped owner advisory lock and counts live leases again. Attempt creation, running state and events share one SQL statement. Provider calls remain outside these transactions.

Checkpoint reconciliation scans a bounded graph, so high fan-out increases database reads. The 12 ms default poll interval trades more idle queries for quicker dispatch. Tune POLL_MS and observe PostgreSQL CPU.

To test additional workers use `docker compose up -d --scale worker=2`. API replicas share token hashes, idempotency keys and Quartz's clustered tables. Use the optional Nginx override in infrastructure/replicas.yml for two APIs and two workers. Long-lived SSE requests require proxy timeouts above the heartbeat interval and disabled buffering. Reconnects can land on another replica.

The scale profile starts Redis and RabbitMQ for evaluation. Neither carries authoritative data. The JobTransport boundary currently has one PostgreSQL implementation. Introducing RabbitMQ requires an outbox committed with each job and durable deduplication on consumption. Do not publish directly during a checkpoint transaction.

Each worker caches up to 96 parsed plans in least-recently-used order. Definitions above 32,768 characters bypass the cache. The key is the full immutable definition, so changes select a new plan. Only a database-selected job can reach that cache. Execution inputs, credential values, authorization decisions and session checks stay outside it. API replicas share PostgreSQL request counters.

Successful attempts use one SQL statement to take the run lock, delete a matching unexpired lease, and persist the attempt, node, log and event. Each write depends on the fenced deletion returning a row. Downstream reconciliation and job creation remain in the same transaction. A failed log write rolls the transaction back. Retry, cancellation and uncertain effects retain separate handling.

The load-balanced proxy uses Docker DNS with a three-second refresh, shared upstream failure tracking and persistent API connections. It can switch peers on connection failure. It avoids automatic replay of sent POSTs. Clients retry ambiguous workflow submissions with the original Idempotency-Key. Use a separate durable load balancer and database failover solution across physical machines.
