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

## Security, distributed execution and recovery on 29 December 2026

All checks used generated local identities and test keys. No AWS deployment, real credentials or live provider calls were used. See [test commands](docs/TESTING.md).

| Area | Implementation and local evidence |
| --- | --- |
| Runtime security | The production profile requires restricted database privileges, secure cookies and read-only secret files. The isolated TLS lab ran migrations separately and completed a workflow as forge_runtime. Tests rejected admin assignment, audit deletion, version edits, a missing CSRF header, API documentation access and unapproved connector destinations. |
| Credentials | The editor supports encrypted values and operator-mounted aliases. Tests covered metadata redaction, invalid paths, missing or blank values and rotation. See [security](docs/SECURITY.md). |
| Replicas | Two APIs shared a PostgreSQL request budget. Alternating requests succeeded 30 times and the next returned 429. Two workers shared a four-lease owner quota. Global attempt fences prevent stale checkpoints. Renewals are limited to current, unexpired work. |
| Controls | Pause and cancellation drained active work without starting descendants. Restart requires a terminal run. The final backend regression covers cancelling after a paused lease expired as well as cancelling during an uncertain write. |
| Recovery | PostgreSQL stopped for longer than a lease. The read recovered on attempt two and the trigger ran once. A separate worker kill also recovered. Both workers were killed after Mailpit delivery and before checkpoint commit. Ordinary retry, restart, another owner and stale or duplicate decisions were rejected. The owner confirmed the result and the workflow completed with exactly one local receipt. See [recovery](docs/RECOVERY.md). |
| Verification | Maven verify passed 22 tests with zero skips, including PostgreSQL Testcontainers. Vitest passed 2, Chromium passed 2 and the TypeScript / Vite build succeeded. Session, SSE, all six workflow templates, signed webhook deduplication and Quartz checks passed. The disposable restore contained 55 versions and 3,057 nodes. |
| Load | All 100 concurrent workflows completed. Both k6 scripts accepted 100/100 submissions each. Dispatch p95 was 25 ms sequentially and 1,341 ms in the single-owner burst. The original 50 ms target applies to low load. See [measurements](docs/BENCHMARKS.md). |

## Follow-up verification on 29 December 2026

| Area | Changes and evidence |
| --- | --- |
| Performance | Shared workflow read locks, shorter owner admission locks, set-based initialization and batched claim writes. V7 indexes unfinished workflows and prioritized jobs. A rolled-back 100-job EXPLAIN ANALYZE used the priority index. Graph planning p95 was 8.252 ms for 100 nodes. |
| Load | Final Alpine runtime dispatch p95 was 28 ms across 50 sequential runs. Three 100-request bursts completed all 300 workflows. Burst dispatch p95 was 1,366, 1,549 and 781 ms respectively. The earlier 1,341 ms baseline falls inside this range. The low-load target was met and a sustained burst improvement remains unproven. [Measurements and resource samples](docs/BENCHMARKS.md) |
| Dependency checks | Upgraded Spring Boot to 4.2.1 and springdoc to 3.3.1. Trivy initially flagged 37 Java findings on the intermediate Spring Boot 3.5.16 build. The 29 December database returned zero findings on the final inventory of 128 packaged Java libraries and 274 locked npm packages. Findings depend on scanner coverage and the generated inventory. |
| Runtime images | The original Java and web OS inventories had 233 and 19 findings respectively. Switched the Java runtime to Alpine, upgraded packages in both runtime stages and replaced the Bash health check. The rebuilt Java image had 73 OS packages and web had 72, with zero Trivy findings in either. Trivy 0.69.3 lacked an end-of-life entry for Alpine 3.24. The scan covers these two application images only. |
| Runtime isolation | Both locked services ran as UID 1000 with read-only filesystems on the internal network only. Worker application routes returned 404 and unauthenticated API metrics returned 401. OpenAPI was hidden in production and returned 38 paths to an authenticated demo account. |
| Security | Password changes and session rotation use consistent account locking. Logout revokes a session even if only the access cookie arrives. Administrator audit export supports pagination. Credential changes and their redacted audit events commit together. Production startup checks RLS, replication and grants on protected tables. Local TLS, secret rotation and restricted SQL checks passed. |
| Recovery | An interrupted safe action enters the normal failure path after five lost leases. A dispatched mutation still requires review. A 38-second database interruption crossed multiple lease intervals. The read recovered on its second attempt. Worker loss after local mail delivery left one receipt after reconciliation. The final restore contained 131 versions, 12,404 nodes and six decisions. Review ownership, outstanding job and fence checks passed. |
| Editor | Workflow and execution lists support name search, status filtering and date ordering across pages. Added daily and weekly schedule controls, mapping fields with upstream suggestions and a version change summary. Chromium verified save, filter, compare, restore and execution inspection. |
| Storage | Added an opt-in local ArtifactStore with owner isolation, exact byte limits and atomic publication. Tests covered partial writes, size violations, cross-owner denial, reopening and deletion. [Setup](docs/SECURITY.md) |
| Rolling worker loss | Two accounts submitted 1,200 requests in duplicate pairs for 120 seconds. A worker was killed during submission and restarted after ten more waves. All 600 distinct workflows finished successfully with no duplicate successful node attempts. |
| Operations | Inspected all eight Grafana panels on loopback and queried the backing metrics. Four Prometheus alert rules cover target loss, stalled work, pending reviews and renewal errors. Local promtool scenarios passed. |
| Test gates | Maven verify passed 26 tests with zero failures or skips. Both Vitest tests, TypeScript, Vite and three Chromium scenarios passed. The six templates, signed duplicate hooks, shared limits, session and SSE checks, pause and cancel, three Quartz firings, restart and restore passed. Both k6 scripts accepted 100/100 submissions each. [Reproduction instructions](docs/TESTING.md) |

## Heavy load and local failover · 29 December 2026

Reduced database round trips for admission, dispatch, fenced checkpoints and completion. Workers reuse up to 96 validated plans for small immutable graphs. Owner quotas still use a fresh snapshot after locking. Nginx shares upstream health across processes and reuses connections. The new regression tests exercise concurrent completion and quota rejection with idempotent replay.

| Median of five 100-workflow bursts per build | Before | After | Change |
|---|---:|---:|---:|
| Workflows per second | 16.68 | 20.86 | +25.0% |
| Burst completion | 5.994 s | 4.795 s | −20.0% |
| Submission p95 | 1,755 ms | 993 ms | −43.4% |
| Dispatch p95 | 977 ms | 789 ms | −19.2% |
| Dispatch p99 | 985 ms | 806 ms | −18.2% |
| Workflow duration p95 | 4,419 ms | 3,593 ms | −18.7% |

All 1,200 workflows succeeded across the measured bursts and two excluded warm-ups. The builds ran sequentially on one workstation. Individual burst results overlapped. [Method and measurements](docs/BENCHMARKS.md) · [Raw samples](docs/cluster-bursts.csv)

The 600-second soak completed **6,016/6,016 workflows** with 616 intentional replays, no client retries and no duplicate successes across 30,080 nodes. The surviving replicas accepted 907 workflows while one API and worker pair at a time was down. All nine expired attempts moved to a different worker within 12.158 seconds of original attempt start.

Submission p95 was 35 ms and workflow p95 was 428 ms overall. Workflow p95 reached 17.121 s and 5.151 s in the two fault windows with deliberately slow reads, then fell to 120 ms and 157 ms in the following windows. Both simulated hosts shared a physical machine, proxy and database. An interrupted earlier run is excluded. [Soak samples](docs/cluster-soak.jsonl)

### Local regression results after optimization

* Maven verify passed 28 tests with zero failures, errors or skips. Both frontend unit tests, the TypeScript and Vite build, and all three Chromium tests passed.
* Shared limits, session and SSE replay, six templates, pause and cancellation, three Quartz firings and restart passed. The read recovered across a 38-second database outage. Reconciliation after both workers crashed left one Mailpit receipt. Restore verified 175 versions, 63,458 nodes and seven reviews in the accumulated lab database.
* The 50-run low-load check recorded 21 ms dispatch p95. An independent 100-run regression burst finished in 3.862 seconds at 25.89 workflows/s with zero failures. This additional run is excluded from the comparison above. Both k6 scenarios passed 100/100 checks.
* Local TLS, secret rotation, restricted database privileges and alert rule tests passed. The offline scan reported zero findings for 128 packaged Java libraries, 274 npm packages and the two application OS inventories (73 and 72 packages). The scanner lacked Alpine 3.24 end-of-life data.

* The separate rolling-worker rerun completed 630/630 distinct workflows with duplicate submissions collapsed and no duplicate successful node attempts. All eight Grafana panels returned data. The local test stacks were stopped with volumes retained. No live credentials or AWS services were used.

## Draft preview and simulation · 29 December 2026

The generator and templates share an interactive diagram with stage columns, labelled routes, a step inspector and editable drafts. Preview animation shows possible connections. During execution, node status and route values come from PostgreSQL. Simulation replay highlights recorded routes without invoking connectors. The right panel separates simulation input and mock responses from live run input.

The nine built-in examples include payment status notifications. This template validates a signed webhook payload, selects the paid or failed email path and logs unrecognized statuses. It does not process charges. The offline rule-based generator can combine notification steps and schedules with selected patterns and rejects unsupported prompts. External model quality is unverified.

## Pattern library and prompt composition

The original n8n index contains 131,648 reference records grouped into 17,257 structures across 26 categories. The expanded catalog below includes WorkflowBench. Offline composition supports new combinations of triggers, comparisons, conditional paths, delays, API reads, transformations and notifications. Retrieved connections inform suggested actions. The optional model receives bounded structural examples. No model weights were trained. Review, simulation and activation remain separate. [Method and limits](docs/AUTOMATION_PATTERNS.md)

The lower-left minimap uses connector icons, graph links, the current viewport and node selection. Zoom and pan controls moved to the lower right.

The final local run passed 31 Java tests, two frontend unit tests, five Chromium scenarios and all seven built-in template smoke runs. Chromium verified search, supported-step adaptation, icon navigation and simulation of a novel five-node conditional workflow. Regenerating the index from the pinned source produced identical bytes.

## Local language model · 30 December 2026

The optional Qwen3 4B Instruct service runs on CPU in the isolated Compose lab. Generate selects it when healthy. It uses schema-constrained JSON and a server-side compiler, can generate without a matching template, and never sends failed prompts to a cloud provider. Drafts remain inactive for review. See [local AI setup and limits](docs/LOCAL_AI.md).

| Prompt task | Generation time | Verified simulation result |
|---|---:|---|
| Rename warehouse and parcel fields and uppercase the warehouse code | 9.670 s | Returned PNE and preserved tracking number 381 |
| Convert an ISO shipping date | 8.220 s | Returned 17/02/2026 |
| Branch above 65 percent humidity | 15.256 s | 66 returned Damp and 65 returned Dry |

These are individual local API timings. All four simulations used new payloads. The first iteration exposed an inclusive threshold and malformed branch output. The compiler now preserves unambiguous numerical boundaries and the model output is constrained by a schema. Valid structure still requires the user to check meaning and destinations. No paid key or AWS deployment was used.

Local verification passed 35 Java tests, two frontend unit tests, five browser regressions and one real Qwen browser scenario. The browser created a fourth workflow that renamed an airport field and converted `blr` to `BLR`. All seven built-in templates passed their local smoke checks. The browser checks ran in two batches to respect the demo authentication limits. A delayed viewport adjustment after adding a node was replaced with a frame-based fit following a drag regression.

## Ready-made template search and file workflow handling

Both template searches recognize `automation of ticket canclation`. The generator also offers a direct preview for ticket cancellation. The demo checks confirmation before sending a request to the local mock. A confirmed DEMO-1001 gets a simulated receipt, other confirmed IDs go to review and unconfirmed requests skip the call. No provider records or funds change.

Patterns requiring binary reads, binary conversion or command execution explain the unsupported steps before generation. The alternative File metadata validation template checks a supplied file name and size against a 5 MB limit. It never opens a file. Invalid or templated HTTP URLs produce a fixed-address validation message without echoing the rejected URL.

Local verification passed 36 Java tests, 2 frontend unit tests, 7 Chromium scenarios and all 9 template execution checks. The registration scenario hit the shared sign-up limit during overlapping runs and passed in isolation with limits unchanged. Worker checks covered all three ticket routes and file sizes of 5,000,000 and 5,000,001 bytes. Qwen generated three workflows locally and passed four simulation checks. No external credentials or AWS deployment were used.

## Searchable drafts and local agent improvements

Templates → Search full library covers 241,560 indexed examples grouped into 124,992 patterns. The additional WorkflowBench archive contributed 109,912 usable examples and 107,735 grouped patterns. The importer skipped 421 records. It reads JSON only and retains topic categories, action names and counts.

| Source | Connected drafts | Partial matches | Reference only |
| --- | ---: | ---: | ---: |
| n8n | 46 | 8,850 | 8,361 |
| WorkflowBench | 0 | 39,891 | 67,844 |
| Total | 46 | 48,741 | 76,205 |

All 46 connected drafts passed local worker simulations with mock services. These drafts preserve recorded main routes and use sample configuration. Partial conversion keeps supported paths reachable from one recorded trigger. Where the recorded path cannot be used, manual starters suggest links between compatible outputs and inputs and label them in the preview. The distinct partial starter filter groups repeated matches into 1,365 action combinations. No conversion is a guarantee of live provider behavior. Nine curated templates remain available separately.

The Java audit validates every converted graph, exercises individual actions using synthetic inputs and mocks, and checks six new local operations. Qwen can use a validated routing example when the requested operations match. Generation preserves explicitly named separators for a single split and supplies data operation instructions selectively. The model weights are unchanged.

Final local checks passed 39 Java tests, 2 frontend unit tests, 9 curated template runs, 46 connected simulations and 5 Qwen API output checks across 4 prompts. All 8 Chromium scenarios passed across batches. Registration hit the demo rate limit in the combined run and passed in isolation without changing limits. The first Qwen run chose the wrong split separator and produced an invalid mapper configuration. Both regressions passed after narrowing the extra instructions and preserving explicit separators. No real service credentials or AWS deployment were used.

## Template diagram corrections

Of 48,741 partial patterns, 720 retain a recorded path from a single trigger and 2,519 have suggested links between compatible fields. The other 45,502 are now offered as manual local adaptations with structured result mappings. Counts describe source patterns and include repeated draft shapes. The preview distinguishes inferred data links from retained paths. Previously saved drafts keep their original definitions and positions.

The layout orders true and false branches by their output ports and centers joins. Browser testing verified that a saved split-and-count starter passed the actual array to the counter and returned 3 for `red,green,blue`. All 46 connected drafts passed simulation with mock services. This check does not establish live provider behavior.

## Execution of previously unlinked starter patterns

All 45,502 local adaptations passed the in-process catalog test using native executors and simulated external responses. These source rows produce 973 distinct graph structures. Of the rows, 24,974 use only local operations and 20,528 include at least one connector. The test uses sample data and does not verify the original third-party workflows. The 76,205 reference-only patterns are separate.

The browser and workers verified list selection, counting and a named output assembled from two parallel branches. The isolated workers executed the published list workflow twice with different arrays and indices, without connector mocks. See [catalog behavior and sample input](docs/AUTOMATION_PATTERNS.md#local-adaptations).

Final local verification passed 42 Java tests, 3 frontend unit tests, 8 browser scenarios across two batches, all 9 curated smoke runs and all 46 connected simulations. The automated checks used no paid API credentials or AWS deployment.

## Prompt-based revisions and sample checks

Local verification passed for 46 backend tests, 3 frontend unit tests, 8 browser scenarios and the smoke suite. Two browser scenarios passed on sequential rerun after concurrent sessions hit the sign-in limit. The rebuilt planner passed all 7 output checks from five Qwen prompts and one follow-up, including the threshold boundary and the unique-count regression. The two prompt browser scenarios also passed again on the final build.

* Generated local previews support follow-up requests and up to ten undo steps. Threshold changes, daily and weekday schedules, Slack and Discord swaps, and branch-specific notifications or logging use direct edits. An ambiguous branch request leaves the draft unchanged and asks for a path.
* Local Qwen can rewrite a draft using the current steps, routes, sample and requested change. The planner checks a generated sample with simulated services and can retry once after validation fails. A preview stays inactive until the user approves, publishes and activates it.
* The offline composer recognizes more numeric comparisons and unique counts. Qwen plans can recover a missing list binding from a parent that returns items. See [local prompt examples](docs/LOCAL_AI.md).
* Review field mappings and destinations after free-form revisions. A successful sample checks only the path taken by that input. Real connector delivery and other branches require separate verification.

## Remaining boundaries

* The private TLS lab blocks external access. Live provider contracts, managed secret projection, production egress allowlists, physical host loss, database promotion and multi-hour soak remain unverified. External generation requires an authorized credential.
* A database checkpoint cannot guarantee exactly-once delivery to another service. Verify provider evidence before resolving an uncertain write. The local outage tests cover a single PostgreSQL server and workers on one Docker host.
* PostgreSQL owns the queue and shared limits. Redis and RabbitMQ are optional infrastructure. The original design asks for cache evaluation and a replaceable job transport. No broker cutover or distributed cache is enabled. The PostgreSQL connector targets the restricted customers schema.
* The file adapter requires shared private storage across hosts. JSON checkpoints remain in PostgreSQL. The local audit API and Prometheus rules require an independent archive and alert delivery service for off-host operation.
* Dynamic references to skipped ancestors fail during evaluation and joins wait for all parents. Nested mappings retain JSON editing. Synthetic accounts, workflows, test keys and scan reports remain in local lab storage.
