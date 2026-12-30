# Flow Forge AI

A Java 21, Spring Boot 4 and React workflow studio with a PostgreSQL job queue. The local Compose deployment runs an API, a separate worker, Nginx, PostgreSQL, WireMock, Mailpit and an isolated sample database.

Build workflows on a visual canvas, generate drafts with an optional local AI model, and simulate each step before publishing.

[Local AI](docs/LOCAL_AI.md) · [Automation library](docs/AUTOMATION_PATTERNS.md) · [Architecture](docs/HIGH_LEVEL_DESIGN.md) · [Testing](docs/TESTING.md) · [Implementation status](IMPLEMENTATION_STATUS.md)

## Repository layout

| Directory | Contents |
| --- | --- |
| [backend](backend/) | Spring Boot API, workflow planner, workers, database migrations and Java tests |
| [frontend](frontend/) | React editor, workflow previews and browser tests |
| [infrastructure](infrastructure/) | Compose configurations, mock services and monitoring |
| [scripts](scripts/) | Local setup, catalog indexing and recovery checks |
| [tests](tests/) | Integration, load, security and failover scenarios |
| [docs](docs/) | Architecture, API reference, benchmarks and operations guides |

## Run locally

Use Docker Desktop with Linux containers and recent Compose v2. From the repository root run

```sh
docker compose up --build
```

Open [Flow Forge](http://127.0.0.1:8098), create an account with a password of at least ten characters, then choose **Templates → API data processing → Preview → Use draft**. Publish, choose Run and start the published version. Click a node to inspect its input and output. [Mailpit](http://127.0.0.1:8026) receives demo mail. [Swagger UI](http://127.0.0.1:8098/swagger-ui/index.html) requires an active session.

* Choose **Test** for a draft simulation. For the API example, set the sample to `{"trigger":{},"mocks":{"n1":{"statusCode":200,"body":{"items":[]}}}}`. Missing external results fail closed.
* Drag from a teal output port to the grey input of another node. Red ports route errors. Hover over branch ports to see route names. Select nodes with Shift or Ctrl. Use Ctrl+C/V/D/Z/Y and Delete. Advanced JSON exposes typed configuration.
* In JSON Mapper, add named output fields and select upstream values. In a scheduled trigger, choose a day, time and time zone. Compare a published version to the draft to see which fields changed.
* Use name and status filters in Workflows and Executions. A run marked **Needs review** requires evidence from the destination before you confirm a result or authorize another attempt. See the [recovery runbook](docs/RECOVERY.md).
* Choose a scheduled or webhook trigger to replace the manual start. Publish, then activate. Find the next fire time or endpoint under **Triggers**. A publish deactivates the previous trigger. Manual Run always uses the last published definition.
* GitHub automation and customer registration need a new credential with destination `webhook-trigger`. Select it on the start node. See [signed requests](docs/API_REFERENCE.md). For registration use a unique sample email. Demo Discord routes to WireMock. The retry scenario alternates 503 and 200.
* **Generate** opens the prompt on the right. Local rules recognize common tasks and can combine API reports with schedules and notifications. Try “Daily API report by email” or “Payment status notifications”. Only choosing an OpenAI credential sends the prompt to a provider. Review the animated diagram and choose **Use draft** to create an inactive workflow.
* In the editor choose **Test → Load example → Start simulation**. Change the payment sample's status from `paid` to `failed` to try the other email branch. Other statuses go to the log. Select a step to inspect its recorded input and output. **Replay flow** highlights the recorded path without rerunning actions or reproducing their timing. The payment template consumes status events and never initiates a charge.

Compose creates random database and encryption keys on first start. Preserve the keys volume separately from the database backup. Use `docker compose down` to stop the stack and keep the volumes. Do not remove the volumes if you need the stored workflows. The local profile uses loopback HTTP and trusted demo endpoints. Review [security](docs/SECURITY.md) before any network deployment.

## Engineering

### Free local AI for workflow drafts

On Windows with Docker Desktop, run `./scripts/start-local-ai.ps1` from PowerShell. This starts the isolated demo at [Flow Forge](http://127.0.0.1:18098/) and downloads the pinned 2.50 GB model once. Use `./scripts/start-local-ai.ps1 -Offline` after the images are built. Keep the model under `.local` outside version control.

Choose **Generate → Qwen3 4B · Local AI**. Try “Manual trigger. If the numeric field humidity is above 65, output the text Damp, otherwise output the text Dry. Use a separate text formatter on each branch.” Review the diagram, choose **Use draft** and **Test** with different values. No API key is needed. [Setup, supported operations and limitations](docs/LOCAL_AI.md)

**Templates → Ready-made templates** has nine editable examples. Search for `ticket cancellation`, choose **Preview → Use draft → Test → Start simulation**. Set `trigger.confirm` to false to skip the request or change `mocks.cancelTicket.body.status` to `NOT_ELIGIBLE` to test review. Published demo runs use a local mock that accepts only `DEMO-1001` and returns a simulated receipt. No ticket or payment is changed.

**File metadata validation** compares a supplied `sizeBytes` with 5,000,000. It cannot read binary files or execute commands. Use fixed URLs for HTTP steps and put dynamic fields in supported request bodies.

**Templates → Search full library** searches 124,992 patterns. Try `manual API Slack` with **Connected drafts** or `WorkflowBench text split count` with **Distinct partial starters**. Expand the result, preview it and choose **Use draft → Test → Start simulation**. A connected draft preserves recorded main links with sample configuration. For a local adaptation, search for `WorkflowBench choosefromlist count` under **Distinct partial starters**. Enter an array in `trigger.items` and a zero-based `trigger.index`. The final step returns the selected item and list count. Adaptations use native actions and omit unsupported source steps. Review sample destinations, triggers and permissions before publishing. [Sources, coverage and regeneration](docs/AUTOMATION_PATTERNS.md)

Try **Generate** with “Webhook, if amount exceeds 100 then Slack and Discord otherwise log”. Open the draft, click **Test** and change the sample amount to exercise both paths. The lower-left overview uses the same symbols as the canvas. Select a symbol to inspect its node. [Pattern sources, regeneration and limitations](docs/AUTOMATION_PATTERNS.md)

Run backend checks with `cd backend && ./mvnw verify` or `mvnw.cmd verify` on Windows. Docker must be running. In frontend run `npm ci`, `npm test` and `npm run build` with Node 24. [Testing](docs/TESTING.md) covers browser tests, failure scenarios and the benchmark harness.

[Status](IMPLEMENTATION_STATUS.md) · [Architecture](docs/HIGH_LEVEL_DESIGN.md) · [Components](docs/LOW_LEVEL_DESIGN.md) · [Database](docs/DATABASE_DESIGN.md) · [Execution](docs/EXECUTION_ENGINE.md) · [Scaling](docs/SCALABILITY.md) · [Deployment](docs/DEPLOYMENT.md) · [Recovery](docs/RECOVERY.md) · [Measurements](docs/BENCHMARKS.md) · [Decisions](docs/ARCHITECTURE_DECISIONS.md)

## Local resilience and security checks

Run `./scripts/verify-cluster.ps1` and `./scripts/verify-locked.ps1` in PowerShell with Docker Desktop. Reserve the forgecheck and forgelocked projects for disposable tests. The cluster script stops workers and PostgreSQL during active workflows. See [setup and coverage](docs/TESTING.md), [uncertain write recovery](docs/RECOVERY.md) and [verified results](IMPLEMENTATION_STATUS.md).
