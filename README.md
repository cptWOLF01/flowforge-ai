# Flow Forge

A Java 21 and React workflow studio with a PostgreSQL job queue. The local Compose deployment runs an API, a separate worker, Nginx, PostgreSQL, WireMock, Mailpit and an isolated sample database.

## Run locally

Use Docker Desktop with Linux containers and recent Compose v2. From the repository root run

```sh
docker compose up --build
```

Open [Flow Forge](http://127.0.0.1:8098), create an account with a password of at least ten characters, then choose **Templates → API data processing → Preview → Use draft**. Publish, choose Run and start the published version. Click a node to inspect its input and output. [Mailpit](http://127.0.0.1:8026) receives demo mail. [Swagger UI](http://127.0.0.1:8098/swagger-ui/index.html) requires an active session.

* Choose **Test** for a draft simulation. For the API example, set the sample to `{"trigger":{},"mocks":{"n1":{"statusCode":200,"body":{"items":[]}}}}`. Missing external results fail closed.
* Drag from a teal output port to the grey input of another node. Red ports route errors. Hover over branch ports to see route names. Select nodes with Shift or Ctrl. Use Ctrl+C/V/D/Z/Y and Delete. Advanced JSON exposes typed configuration.
* Choose a scheduled or webhook trigger to replace the manual start. Publish, then activate. Find the next fire time or endpoint under **Triggers**. A publish deactivates the previous trigger. Manual Run always uses the last published definition.
* GitHub automation and customer registration need a new credential with destination `webhook-trigger`. Select it on the start node. See [signed requests](docs/API_REFERENCE.md). For registration use a unique sample email. Demo Discord routes to WireMock. The retry scenario alternates 503 and 200.
* AI generation defaults to deterministic template selection. Select an OpenAI credential to send a prompt externally. Inspect and accept the preview to create an inactive draft.

Compose creates random database and encryption keys on first start. Preserve the keys volume separately from the database backup. Use `docker compose down` to stop the stack and keep the volumes. Do not remove the volumes if you need the stored workflows. The local profile uses loopback HTTP and trusted demo endpoints. Review [security](docs/SECURITY.md) before any network deployment.

## Engineering

Run backend checks with `cd backend && ./mvnw verify` or `mvnw.cmd verify` on Windows. Docker must be running. In frontend run `npm ci`, `npm test` and `npm run build` with Node 24. [Testing](docs/TESTING.md) covers browser tests, failure scenarios and the benchmark harness.

[Status](IMPLEMENTATION_STATUS.md) · [Architecture](docs/HIGH_LEVEL_DESIGN.md) · [Components](docs/LOW_LEVEL_DESIGN.md) · [Database](docs/DATABASE_DESIGN.md) · [Execution](docs/EXECUTION_ENGINE.md) · [Scaling](docs/SCALABILITY.md) · [Deployment](docs/DEPLOYMENT.md) · [Recovery](docs/RECOVERY.md) · [Measurements](docs/BENCHMARKS.md) · [Decisions](docs/ARCHITECTURE_DECISIONS.md)
