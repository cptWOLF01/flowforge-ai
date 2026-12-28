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
