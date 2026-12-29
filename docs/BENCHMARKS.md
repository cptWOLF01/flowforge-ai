# Local measurements

Recorded on the development workstation on 28 December 2026. Intel Core i5-12450HX, 12 logical processors, Windows and Docker Desktop Linux engine 29.7.2 with 11.54 GiB available to containers. Java 21 using default JVM ergonomics, no explicit heap flags. One Java API, one 12-slot Java worker, PostgreSQL 17 Alpine with default server settings, 16 Hikari connections per Java process. WireMock and Nginx ran on the same machine. No production network requests. This is a short functional benchmark, without isolation from other workstation activity.

| Sample | p50 ms | p95 ms | p99 ms |
| --- | ---: | ---: | ---: |
| 100-node chain planning, 500 iterations after 100 warmups | 1.018 | 1.951 | 3.082 |
| Dispatch, 50 sequential runs, 12 ms poll | 19 | 30 | 48 |
| Submission through HTTP 202, 100 simultaneous requests | 1348.11 | 1969.60 | 1984.99 |
| Dispatch in burst | 513 | 968 | 981 |
| Mock HTTP node in burst | 22 | 32 | 53 |
| Database run duration in burst | 3628 | 3784 | 3795 |

The 100 requests completed successfully in 5.835 s including client polling, approximately 17.14 completed workflows/s and zero failed workflows. Each ran a manual start, GET /jobs, JSON mapping, filter and log. The initial 35 ms poll interval yielded 59 ms p95 under low load. At 12 ms two low-load samples yielded 37 and 30 ms p95. The low-load target was met here. Burst dispatch exceeded 50 ms. One earlier burst finished in 5.525 s. A single resource sample near that burst measured API 25.92% CPU and 375.2 MiB, worker 138.87% and 378.5 MiB, PostgreSQL 82.91% and 115.5 MiB. These are instantaneous Docker samples, not peak or average utilization.

The planning measurement excludes HTTP, authorization and credential checks. Dispatch is the difference between execution creation and trigger start in database timestamps. HTTP duration is node start to checkpoint, including connector and persistence overhead. Submission includes database row-lock wait. The burst shares an account and workflow, so submissions serialize on workflow and quota locks. All steps also require database claims. Mock latency is small compared with queue delay. Investigate lock waits, pool saturation and transaction counts before adding worker replicas.

Reproduce with EngineTest.benchmark, tests/low-load.mjs and tests/benchmark.mjs. The optional k6 script tests HTTP acceptance only. Set WORKFLOW to the ID of a local published mock workflow and ACCESS to a temporary test access cookie in the process environment and run `k6 run tests/load.js`. The separate tests/k6-demo.js uses an isolated generated identity in the Compose network. With grafana/k6:1.3.0, 100 of 100 submissions returned 202. Across 104 HTTP calls including setup, median duration was 825.57 ms, p95 was 1.44 s and there were no HTTP failures. This measures acceptance. The Node benchmark separately waited for completed runs.

```sh
docker run --rm --network flowforge_default -v "$PWD/tests:/checks:ro" grafana/k6:1.3.0 run /checks/k6-demo.js
```

A subsequent Maven verify run after the monitoring additions measured 1.072 / 4.502 / 8.218 ms for the same planning p50 / p95 / p99. The short samples show workstation variability.

An EXPLAIN ANALYZE of the simplified pending-job query after the burst showed a sequential scan, quicksort using 25 KiB and 0.241 ms execution with zero pending rows. This does not establish index behavior at scale. Repeat on a populated test queue using the real join query.

```sql
BEGIN;
EXPLAIN (ANALYZE, BUFFERS)
SELECT j.* FROM execution_jobs j JOIN workflow_executions e ON e.id=j.run
WHERE e.status IN ('QUEUED','RUNNING','WAITING') AND j.due<=now()
AND (j.lease IS NULL OR j.lease<now())
ORDER BY j.priority DESC,j.due LIMIT 1 FOR UPDATE OF e,j SKIP LOCKED;
ROLLBACK;
```

## Two replicas per service on 29 December 2026

The isolated Compose project ran two APIs, two workers, a four-lease owner quota, 12-second leases and two-second heartbeats. Fifty sequential runs measured dispatch at 14 / 25 / 30 ms (p50 / p95 / p99). The three-second Quartz schedule fired three times in the 11-second observation window.

All 100 concurrent runs for one account succeeded in 6.77 seconds including polling, or 14.76 completions per second. The 50 ms goal applies to low load. This burst measures queueing behind the owner quota on one workstation.

| Burst sample | p50 ms | p95 ms | p99 ms |
| --- | ---: | ---: | ---: |
| HTTP acceptance | 1346.81 | 1944.93 | 1997.85 |
| Dispatch | 746 | 1341 | 1397 |
| Mock HTTP node | 24 | 42 | 50 |
| Database run duration | 4765 | 5089 | 5101 |

Each k6 harness accepted 100 of 100 requests using generated lab accounts. The cluster script passes FORGE_TEST_LAB=1 to load.js to create a disposable session inside the test network.

## Optimized admission and dispatch on 29 December 2026

The first Spring Boot 4.2.1 run, before the Alpine runtime change, used the same two APIs, two workers, four leases per owner and five-node mock workflow as the earlier cluster sample. The 100-node planning test measured 1.429 / 8.252 / 12.180 ms. Dispatch across 50 sequential runs measured 14 / 25 / 33 ms, meeting the low-load p95 target. Quartz fired four times during the scheduling check.

| 100 simultaneous submissions | p50 ms | p95 ms | p99 ms |
| --- | ---: | ---: | ---: |
| HTTP acceptance | 1411.25 | 2060.08 | 2098.66 |
| Dispatch | 782 | 1187 | 1210 |
| Mock HTTP node | 35 | 57 | 68 |
| Database run duration | 4651 | 4862 | 4883 |

All 100 workflows succeeded in 6.390 seconds including polling, or 15.65 completions per second. Compared with the earlier 6.77-second sample, burst dispatch p95 decreased from 1,341 to 1,187 ms while acceptance p95 increased from 1,945 to 2,060 ms. The account admission lock and the four-lease limit still serialize some work. These are single workstation samples. The earlier intermediate build also produced a 1,016 ms burst dispatch p95, which illustrates run-to-run variation.

One Docker sample during this burst recorded the following utilization. CPU above 100% spans multiple logical processors.

| Container | CPU | Memory MiB |
| --- | ---: | ---: |
| API 1 | 73.40% | 403.7 |
| API 2 | 26.09% | 415.9 |
| Worker 1 | 200.30% | 385.0 |
| Worker 2 | 179.21% | 385.8 |
| PostgreSQL | 166.20% | 178.1 |

The isolated 100-job selection check used the runnable_priority index. EXPLAIN ANALYZE reported 2.872 ms planning and 0.591 ms execution for one candidate. This excludes the lease update, transaction commit and provider. Reproduce in the idle disposable cluster with `Get-Content -Raw tests/dispatch-plan.sql | docker compose -p forgecheck -f docker-compose.yml -f infrastructure/isolated.yml exec -T db psql -U forge`. The fixture rolls back.

## Final Alpine application images

After the runtime OS update, 50 sequential dispatches measured 15 / 28 / 30 ms. The Quartz check saw three runs. Each burst below completed all 100 submitted workflows. The three values in each latency column are p50 / p95 / p99 in milliseconds.

| Burst | Seconds | Runs/s | HTTP acceptance | Dispatch | Mock HTTP step | Database run |
| --- | ---: | ---: | --- | --- | --- | --- |
| Integrated | 6.92 | 14.46 | 1826 / 2543 / 2615 | 961 / 1366 / 1391 | 38 / 64 / 94 | 5002 / 5556 / 5601 |
| Repeat 1 | 7.88 | 12.69 | 1528 / 2394 / 2452 | 1153 / 1549 / 1559 | 39 / 72 / 83 | 6112 / 6364 / 6394 |
| Repeat 2 | 4.50 | 22.21 | 872 / 1274 / 1310 | 521 / 781 / 819 | 21 / 35 / 47 | 3287 / 3429 / 3441 |

An instantaneous Docker sample during the integrated burst recorded API replicas at 41.06% CPU / 348.4 MiB and 49.79% / 310.7 MiB, workers at 170.54% / 313.3 MiB and 219.62% / 307.7 MiB, and PostgreSQL at 194.58% / 174.1 MiB. Other local activity included container scans and dashboard checks during the test window. The before and after samples do not establish a consistent burst improvement. The target of p95 below 50 ms at low load was met across these builds.

## Heavy-load comparison, 29 December 2026

The baseline was the Alpine build immediately before this pass. Both builds used the isolated lab on the workstation above, two API and two worker replicas, four concurrent leases per owner, the same PostgreSQL volume, 12-second leases and two-second heartbeats. Each burst used a new account and 100 simultaneous submissions of the same five-step WireMock workflow. The two series ran sequentially, with the baseline first. Each series used a single 100-run warm-up followed by five measured bursts. All 1,200 workflows completed, including the two warm-ups.

| Median across five measured bursts | Before | After | Change |
| --- | ---: | ---: | ---: |
| Completed workflows/s | 16.68 | 20.86 | +25.0% |
| Time for 100 workflows including polling | 5.994 s | 4.795 s | −20.0% |
| Submission p95 | 1,755.10 ms | 993.04 ms | −43.4% |
| Dispatch p95 | 977 ms | 789 ms | −19.2% |
| Dispatch p99 | 985 ms | 806 ms | −18.2% |
| Database workflow duration p95 | 4,419 ms | 3,593 ms | −18.7% |
| Mock HTTP step p95 | 66 ms | 44 ms | −33.3% |

Each percentile is calculated per burst, then summarized by its median. The ranges overlap. Baseline dispatch p95 varied from 720 to 1,698 ms and optimized dispatch p95 from 718 to 1,002 ms. JVM warm-up, growing history and workstation activity can affect these numbers. These measurements cover the combined changes. They do not isolate any one optimization or predict production performance.

[Raw burst measurements](cluster-bursts.csv) include the warm-ups and all p50, p95 and p99 results. Run `node tests/compare-bursts.mjs` from the repository root to validate the rows and recompute the changes. See [testing](TESTING.md) for the workload.

## Ten-minute local failover soak · 29 December 2026

Two generated accounts submitted 10 workflows per second for 600 seconds, plus eight slow workflows immediately before each fault. The driver repeated 616 keys concurrently. All 6,632 execute requests resolved to 6,016 unique runs and 6,016 stored idempotency keys. Every run succeeded. Each of the 30,080 nodes recorded one successful attempt. There were zero client retries, quota rejections or unfinished workflows. Submission p95 was 35 ms including the slower response for replay pairs. Database workflow duration p95 was 428 ms overall.

Each simulated host consisted of one API and one worker on the same Docker machine. The test killed the first pair and later the second, leaving PostgreSQL, Nginx and WireMock running. During the two measured down intervals (45.364 and 45.297 seconds), the client received 454 and 453 new run acknowledgements respectively. Both pairs returned healthy. Nine leases expired across the two workers. All nine next attempts ran on another worker. From the original attempt start, the longest interval to replacement was 12.158 seconds and the longest to workflow completion was 19.448 seconds.

| Creation time from first run | Workflows | Duration p95 | Maximum |
|---|---:|---:|---:|
| 0 to <150 s | 1,500 | 126 ms | 834 ms |
| 150 to <196 s, first fault | 469 | 17,121 ms | 20,059 ms |
| 196 to <390 s | 1,939 | 120 ms | 415 ms |
| 390 to <436 s, second fault | 469 | 5,151 ms | 17,350 ms |
| 436 s onward | 1,639 | 157 ms | 562 ms |

The table groups by PostgreSQL creation time using fixed windows around the scheduled faults. It includes deliberate five-second reads competing for the same owner slots. The [driver samples](cluster-soak.jsonl) use cumulative percentiles and measure acknowledgements after each kill returns. Sampled queue depth can miss short spikes. The ten-minute run demonstrates continued service during replica loss. Physical network partitions, database promotion and multi-hour stability remain untested.

An earlier attempt stopped after 2,409 completions when the client exhausted its retry budget. Docker Desktop was offline when work resumed. The cause was unconfirmed. The table and samples cover only the complete rerun with fresh accounts.
