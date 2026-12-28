# PostgreSQL layout

```mermaid
erDiagram
 USERS ||--o{ WORKFLOWS : owns
 USERS ||--o{ REFRESH_TOKENS : authenticates
 USERS ||--o{ CREDENTIALS : stores
 WORKFLOWS ||--o{ WORKFLOW_VERSIONS : snapshots
 WORKFLOW_VERSIONS ||--o{ WORKFLOW_EXECUTIONS : pins
 WORKFLOW_EXECUTIONS ||--o{ NODE_EXECUTIONS : tracks
 NODE_EXECUTIONS ||--o| EXECUTION_JOBS : schedules
 NODE_EXECUTIONS ||--o{ NODE_EXECUTION_ATTEMPTS : records
 WORKFLOW_EXECUTIONS ||--o{ EXECUTION_EVENTS : publishes
 WORKFLOWS ||--o| WEBHOOK_ENDPOINTS : exposes
 WEBHOOK_ENDPOINTS ||--o{ WEBHOOK_DELIVERIES : receives
 WORKFLOWS ||--o| WORKFLOW_SCHEDULES : configures
```

Flyway V1 creates the application schema. V2 uses the PostgreSQL tables supplied with Quartz 2.5.0 without destructive drops. V3 constrains states, protects version rows and adds lookup indexes. V4 rejects invalid persisted status transitions. The execution FK includes both workflow and version. A unique (run,node) key protects each logical activation. Only a single outstanding job can exist for that key. Attempts are append-only except for completion fields.

Archive hides a workflow without deleting history. Daily maintenance at 02:17 UTC removes expired sessions and old events, logs, delivery and idempotency records according to RETENTION_DAYS (default 30). Definitions, checkpoints, attempt records, dead letters and audit rows remain. Size storage accordingly and apply a separately reviewed retention policy to payloads. Nginx caps bodies at 512 KiB. HTTP output is capped at 128 KiB. Use references for large artifacts.
