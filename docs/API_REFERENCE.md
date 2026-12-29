# HTTP interface

All application routes start with /api/v1. Send JSON, cookies and X-Forge set to 1 on modifying requests. Signed webhook calls use their own headers. See /v3/api-docs after login for parameter definitions.

| Path | Methods and body |
| --- | --- |
| auth/register, auth/login | POST email and password |
| auth/me, auth/refresh, auth/logout | GET profile, POST rotate, POST revoke |
| auth/password | POST current and replacement |
| workflows | GET page starting at 0 with optional q, status and oldest, POST schemaVersion 1 graph |
| workflows/{id} | GET, PATCH revision and draft, DELETE archive |
| workflows/{id}/{operation} | POST validate, publish, duplicate, activate or deactivate |
| workflows/{id}/versions | GET list, append /{number} for graph or POST /{number}/restore |
| workflows/{id}/execute and simulate | POST trigger and optional mocks, optional Idempotency-Key, returns 202 |
| executions | GET page with optional q, status and oldest |
| executions/{id} | GET snapshot, append /nodes, /logs or /events for SSE |
| executions/{id}/{operation} | POST pause, resume, retry, cancel or restart |
| executions/{id}/review/{node} | POST by owner with current attemptId and decision APPLIED (include confirmed output) or NOT_APPLIED (permit retry unless cancelling). Stale and duplicate decisions are rejected. See [recovery](RECOVERY.md). |
| credentials | GET metadata, POST name, destination and either secret or mounted secretRef |
| credentials/{id} | PATCH secret, DELETE, POST /test to check decryption |
| templates, nodes | GET definitions, POST templates to save, POST nodes/test with node and sample |
| webhooks, schedules, dashboard, admin/users | GET owner data or administrator list |
| admin/audit | GET as administrator. Pass after as a nonnegative audit ID. Returns up to 500 rows in ascending ID order with id, owner, action and created. |
| ai/generate | POST prompt and optional credentialId for an unpersisted draft |

POST workflows/import performs full publish validation on imports. POST workflows supports starting a new draft with credentials still to be supplied. See the [schema](workflow.schema.json) for the structural contract. A sample definition can be copied from [the examples](../backend/src/main/resources/examples.json). The server returns 409 on a stale revision. Event IDs increase within a run. Send Last-Event-ID to resume. The snapshot notification instructs clients to read the execution again even if old events expired.

## Signed delivery

POST hooks/{endpointId}. Use X-Delivery with a unique alphanumeric, underscore or hyphen identifier, X-Timestamp in Unix seconds and X-Signature as lowercase hex HMAC-SHA256 of the exact UTF-8 bytes of timestamp, a dot, delivery ID, a dot and the raw body. A five-minute window and unique persisted ID guard replay. The signature covers the delivery ID. Duplicate accepted requests return the same run. A GitHub sender needs an adapter to produce these headers. The executable example in tests/smoke.mjs uses a temporary credential.

Quartz configuration uses cron, zone and misfire. Examples are `0 0/5 * * * ?` every five minutes, `0 0 * * * ?` hourly, `0 0 9 * * ?` daily and `0 0 9 ? * MON` weekly. Use an IANA zone. Quartz handles DST according to that zone. Choose SKIP or FIRE_ONCE. Calendar times in a DST gap may be skipped.

For workflow and execution lists, q is a case-insensitive literal substring of the workflow name. The status parameter matches the exact state. Set oldest=true to reverse date order. Filtering runs before pagination. The audit endpoint returns administrator-only JSON and accepts an after cursor starting at zero. Credential events include the ID and action without the secret, its alias or the credential name.
