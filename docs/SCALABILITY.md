# Capacity and scale

Each worker uses a 12-permit semaphore, virtual threads, a local circuit breaker per destination and a pool of 16 database connections. The run quota caps unfinished runs at 125 per account. Locks on an owner serialize quota checks. Job selection locks one available job and its execution with SKIP LOCKED. Transactions never wait on provider requests. Checkpoint reconciliation scans a bounded graph, so high fan-out increases database reads. The 12 ms default poll interval trades more idle queries for quicker dispatch. Tune POLL_MS and observe PostgreSQL CPU.

To test additional workers use `docker compose up -d --scale worker=2`. API replicas share token hashes, idempotency keys and Quartz's clustered tables. Use the optional Nginx override in infrastructure/replicas.yml for two APIs and two workers. Long-lived SSE requests require proxy timeouts above the heartbeat interval and disabled buffering. Reconnects can land on another replica.

The scale profile starts Redis and RabbitMQ for evaluation. Neither carries authoritative data. The JobTransport boundary currently has one PostgreSQL implementation. Introducing RabbitMQ requires an outbox committed with each job and durable deduplication on consumption. Do not publish directly during a checkpoint transaction.

A future cache can use one-hour catalogue TTLs keyed by build ID and 15-minute immutable definition TTLs keyed by workflow and version after authorization. Drop cached metadata at archive or permission changes. Keep credentials and token revocation checks out of caches. Distributed ingress limiting would need an atomic shared counter with a short expiry. No Redis invalidation is needed by this build.
