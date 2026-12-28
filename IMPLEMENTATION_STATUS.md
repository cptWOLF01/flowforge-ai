# Delivery plan
1. Bootstrap Java, PostgreSQL, Compose and cookie authentication.
2. Persist drafts and immutable versions.
3. Connect React Flow to editing and validation.
4. Plan DAGs and resolve typed data.
5. Dispatch leased jobs and reconcile branches.
6. Add restricted connectors, schedules and signed hooks.
7. Stream progress and inspect persisted history.
8. Exercise recovery, fencing and retries.
9. Add isolated tests, templates and assisted drafting.
10. Verify deployment, security and performance. Record evidence below.

## Local verification on 28 December 2026

| Phase | Implemented and checked |
| --- | --- |
| 1 | Git repository, Maven wrapper, npm lockfile, Compose, migrations, registration, login, token rotation, revocation, password replacement and admin denial tested. |
| 2 | Owner-scoped drafts, stale revision rejection, publish, restore, immutable version references and history tested. |
| 3 | Strict TypeScript and production build passed. Chromium created a graph from a dragged node, connected it and restored a prior version. |
| 4 | Typed paths and validation, cycle tests and mock HTTP execution passed. |
| 5 | A parallel report finished with one attempt per node. Concurrent claim and inactive-branch merge tests passed. |
| 6 | Real local WireMock, Mailpit and isolated PostgreSQL connectors completed sample workflows. Duplicate signed deliveries shared one run. Quartz started four runs in the latest 11-second schedule window. |
| 7 | Role and ownership denial, persisted snapshots, SSE replay and live browser inspection passed. |
| 8 | Forced worker termination during a mock read recovered on attempt two. Other steps ran once. Stale claims, rollback, unknown writes, 429, timeout classification, pause, resume and cancellation passed. |
| 9 | All six seeded templates completed. Missing simulation mocks failed closed. Supplied mocks and deterministic local draft generation passed. |
| 10 | Maven verify passed 16 tests. Vitest passed 2 tests and Playwright passed 2. Compose ran with observation services. Both Prometheus targets were up. Grafana reported dashboard provisioning complete. The isolated database restore returned 60 versions and 2,034 nodes with exit code 0. See [benchmarks](docs/BENCHMARKS.md). |

Build and test gates ran across grouped milestones and the integrated build. The frontend was built after the initial backend milestones.

## Remaining boundaries

* Live provider contracts and real credentials have not been exercised. No paid resources were provisioned. The live generation path depends on an authorized OpenAI credential. The local provider selects starter templates from prompt terms.
* This is a local engineering build. It has no production egress firewall, external secret manager, distributed rate limiter, or external artifact store implementation. The PostgreSQL connector supports the restricted customers schema. Redis and RabbitMQ are optional infrastructure only. PostgreSQL owns all queue operations.
* The authenticated server checks graph ancestry. A reference to a dynamically skipped ancestor is detected during evaluation. Join policies resolve after all parents finish. Pause and cancellation use direct locked transitions. Intermediate PAUSING and CANCEL_REQUESTED states are reserved. An operator must reconcile uncertain effects manually.
* Some controls use advanced JSON, including detailed mappings and custom cron configuration. The account and admin views provide password management and a read-only account list. Version comparison is side by side. Workflow and execution lists have fixed newest-first order.
* A complete PostgreSQL outage, recovery after a verified real-world side effect, exhaustive multi-replica failure testing, external provider interoperability and AWS rollout remain unverified. Grafana logged a duplicate built-in table plugin registration during startup. Its dashboard provisioner finished, but the dashboard itself was not visually verified.
* Local tests create synthetic accounts and execution records. They stay in the local data volume. The disposable restoration database was removed by its cleanup trap. See [testing](docs/TESTING.md) and [security](docs/SECURITY.md).
