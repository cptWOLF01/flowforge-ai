# System architecture

```mermaid
flowchart LR
 Browser[React editor] -->|HTTP and SSE| Nginx
 Nginx --> API[Spring API]
 API --> DB[(PostgreSQL)]
 Quartz --> DB
 Quartz --> API
 Worker -->|Claim and checkpoint| DB
 Worker --> REST[Approved services]
 Worker --> Demo[Mock, sample DB and mail]
 Prometheus --> API
 Prometheus --> Worker
 Grafana --> Prometheus
```

One executable supports all, api and worker Spring profiles. The all profile enables both scheduling reconciliation and job polling. The api profile omits the worker poller. The worker profile omits schedule reconciliation but includes the shared HTTP application and clustered Quartz engine. Keep worker ports private. Both processes require identical keys and migrations. Each instance can serve persisted execution events without a sticky session.

The workflow owner controls editable drafts, publication, credential references and history. Transport requests cannot choose a different owner. A signed endpoint maps to its published owner and version. A durable job grants a worker permission to act for that run only while its lease remains current.
