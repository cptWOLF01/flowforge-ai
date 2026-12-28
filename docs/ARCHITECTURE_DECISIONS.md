# Architecture decisions

* The modular monolith keeps one deployment artifact and permits independent API and worker capacity. Independent services would require protocol and distributed transaction management at every checkpoint.
* JPA manages user accounts. Explicit SQL gives queue and workflow code control over PostgreSQL row locks, JSONB, transactional claims and conditional updates. This design depends on PostgreSQL.
* Immutable snapshots allow edits and rollback during execution. Simulations pin a separate unreleased snapshot, so published version numbers can have gaps.
* Kahn ordering supplies structural validation. Runtime edges depend on actual results. ANY_SUCCESS waits for all parents before selecting successful inputs. Waiting costs latency but keeps output deterministic.
* PostgreSQL polling avoids an extra broker in development. Polling creates background load and burst contention. A separate queue would require an outbox and deduplication.
* Opaque rotating cookies allow immediate revocation across replicas. They require a database lookup and same-origin request controls. An offline-verifiable access token would delay revocation.
* SSE provides a server-to-browser event channel and browser reconnect support. The client re-reads database snapshots so an event retention gap cannot hide the final state.
