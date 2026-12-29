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

## Disposable multi-service checks

Install frontend dependencies and Chromium first. Run these PowerShell scripts from the repository root with Docker Desktop running. Reserve both Compose project names for synthetic data only.

* `./scripts/verify-cluster.ps1` builds forgecheck on loopback ports 18098 and 18026. It resets lab auth counters, interrupts PostgreSQL and workers, and exercises shared limits, normal workflow behavior, recovery after Mailpit delivery, benchmarks, restore, k6 and Playwright. It deliberately interrupts service. Run without other traffic.
* `./scripts/verify-locked.ps1` builds forgelocked on loopback TLS port 18198. OpenSSL generates a two-day test certificate if absent. When expired, move the old test pair out of .local/tls and rerun. The suite checks TLS, session protections, restricted SQL grants, credential projection and rotation, and disabled outbound access.

Both stacks retain their volumes. Live providers, long-duration soak, cloud failover and positive external egress remain unverified.

## Extended local checks

The following commands require the disposable forgecheck project. Run the soak, burst measurements and other disruptive checks separately. The soak stops one API and one worker together, then repeats with the other pair. It uses generated accounts and the five-node WireMock workflow. It keeps PostgreSQL, WireMock and the proxy on the same physical machine.

```powershell
$env:FORGE_TEST_LAB='1'
docker compose -p forgecheck -f docker-compose.yml -f infrastructure/isolated.yml up --build -d --wait
node tests/soak.mjs
```

The default is 600 seconds at 10 logical submissions per second across two owners. SOAK_SECONDS accepts 240–780 and SOAK_RATE accepts 2–30. The generator caps outstanding submissions at 64. Every tenth request uses a paired duplicate, and 16 additional slow reads use duplicate keys to exercise lease recovery. The test requires both surviving pairs to make progress, both stopped pairs to rejoin, at least one expired attempt and exactly one successful attempt for each expected node. It also checks the number of persisted executions against the number submitted.

For a burst comparison, run the same command on each build after startup. Exclude only the first warm-up and retain all five measured runs.

```powershell
foreach ($trial in 0..5) {
    node tests/benchmark.mjs
    if ($LASTEXITCODE) { throw 'Burst failed' }
    Start-Sleep -Seconds 2
}
```

After the cluster suite finishes, leave forgecheck running and set `$env:FORGE_TEST_LAB='1'` in PowerShell. Run `node tests/rolling.mjs` on its own. The test kills one worker, sends duplicate submissions for two accounts while the other continues, restarts the worker and checks completion and attempt history. The default is 120 seconds. ROLLING_SECONDS accepts 60 to 600.

Start monitoring with `docker compose -p forgecheck -f docker-compose.yml -f infrastructure/isolated.yml --profile observe up -d --no-deps prometheus grafana`. After two scrapes run `node tests/monitoring.mjs`. It checks scrape health and rules, uses the generated local Grafana login on loopback port 18310 and writes .local/monitoring.png. Run a workflow first to populate timers.

Run `./scripts/scan-local.ps1 -Refresh` from PowerShell 7 after Maven verify. The refresh downloads the pinned scanner image and public advisory database anonymously. Subsequent runs omit -Refresh and use the cache. A network-isolated container scans the npm lock including development dependencies and a CycloneDX inventory of the packaged Spring Boot libraries mapped against the local Maven repository. Inspect .local/scan/sbom.json and .local/scan/fs.json for results. Add -LabImages after building forgecheck to export the Java and web images and check OS packages separately. Scanner coverage depends on the inventory and advisory database.

Exercise the four alerts without interrupting a running service.

```powershell
docker run --rm --network none --mount "type=bind,source=$PWD/infrastructure/alerts.yml,target=/etc/prometheus/alerts.yml,readonly" --mount "type=bind,source=$PWD/tests/alerts.test.yml,target=/tests.yml,readonly" --entrypoint /bin/promtool prom/prometheus:v3.5.0 test rules /tests.yml
```
