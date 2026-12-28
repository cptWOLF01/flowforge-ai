# Verification

Use Java 21, Docker with Linux containers, Node 24 and npm. Run from the repository root unless a directory is specified. The suite creates isolated test accounts and sample runs. Use a disposable local stack for load, restart and recovery checks.

| Check | Command | Coverage |
| --- | --- | --- |
| Backend | `cd backend && ./mvnw verify` | JUnit, Mockito, PostgreSQL Testcontainers, Flyway and packaging. Windows uses mvnw.cmd |
| Frontend | `cd frontend && npm ci && npm test && npm run build` | Vitest, Testing Library, strict TypeScript and Vite |
| Local services | `docker compose up --build -d` | Wait for API startup before running the following checks |
| Session | `node tests/session.mjs` | Cookie flags, session replay, missing request header, role separation, SSE cursor replay, password rotation and logout |
| Workflows | `node tests/smoke.mjs` | Six templates, signed concurrent duplicate deliveries, ownership, simulations with and without mocks, version restore, controls, idempotency and local drafting |
| Browser | `cd frontend && npx playwright install chromium && npm run e2e` | Account, drag and connect, configure and save, publish, version restore, run and inspect |
| Scheduling | `node tests/low-load.mjs` | Sequential dispatch measurements followed by a temporary three-second Quartz schedule |
| Recovery | `node tests/restart.mjs` | **Interrupts the demo worker** during a slow WireMock GET, starts it again and verifies attempt counts. Run alone on an idle disposable stack |
| Restore | `Get-Content -Raw scripts/verify-restore.sh \| docker compose exec -T db sh` | PostgreSQL dump and isolated restore in PowerShell |
| Load | `node tests/benchmark.mjs` | 100 concurrent runs, polling and measured latencies |

RecoveryTest races claimants, expires leases, attempts stale writes, verifies uncertain writes enter review and forces a transaction failure during checkpoint persistence. WorkerTest injects rate limits, timeout, authentication and validation failures and exhausted attempts. EngineTest exercises cycles, data conversion, branch selection and mock isolation. NetworkTest checks representative IPv4, IPv6 and nested response redaction. PlatformTest exercises real Spring MVC and PostgreSQL. Docker Java test clients request API 1.44 for Docker Desktop compatibility.

Use an isolated test provider before enabling external delivery. Live third-party accounts, a full database outage during execution, an actual provider write followed by a process kill, long-duration soak and cloud failover have not been verified. Forced SQL failure and lease expiration cover narrower paths. Local mocks cannot establish provider contract compatibility.
