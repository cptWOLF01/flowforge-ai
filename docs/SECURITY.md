# Trust boundaries

```mermaid
sequenceDiagram
 Browser->>API: Register or login with X-Forge header
 API->>Postgres: Verify BCrypt and role
 API->>Postgres: Save hashes of random session tokens
 API-->>Browser: HttpOnly Strict cookies
 Browser->>API: Request with access cookie
 API->>Postgres: Verify expiry, role and owner
 Browser->>API: Refresh after expiry
 API->>Postgres: Consume old token and create new pair
 API-->>Browser: Rotated cookies
```

Access lasts 15 minutes and refresh lasts seven days. Logout deletes the session. Password replacement revokes all sessions and issues a new pair. Cross-origin writes require a non-simple header with no cross-origin permissions. Signed hooks use their own verification. Keep the proxy and API same-origin. Nginx limits auth and webhook traffic per source IP. Make the proxy the only public entry point. API replicas also share fixed-minute PostgreSQL counters for auth POSTs (AUTH_LIMIT defaults to 40 per IP) and webhook POSTs (600 per IP and 300 per endpoint). An exhausted application budget returns 429 with Retry-After of 60 seconds. Enable TRUST_INGRESS only behind an exclusive proxy that overwrites X-Real-IP. Open event streams recheck access sessions.

The default role is USER. A trusted database operator can add an ADMIN row to user_roles for a verified account. Admin users can read the account list. They still need ownership to fetch a workflow. Keep Swagger private.

## Credential configuration

Use **Credentials → Add credential**. Verification checks decryption and does not send the credential to a provider.

| Destination | Value |
| --- | --- |
| Exact allowed HTTPS hostname | Bearer token for HTTP |
| api.github.com | GitHub token with least necessary issue scopes |
| discord-webhook or slack-webhook | Full HTTPS incoming webhook URL |
| webhook-trigger | Random signing secret shared with the sender |
| api.openai.com | Provider API key |
| smtp-email | Password for operator-configured SMTP_USER and SMTP_HOST, port 587 with required STARTTLS |
| postgres-select, postgres-insert or postgres-update | Password for CONNECTOR_DB_USER at CONNECTOR_DB_URL |

Set ALLOWED_HOSTS to a comma-separated hostname list. HTTP nodes require HTTPS on the default port. Known service connectors build fixed provider URLs. DNS answers are checked and pinned to a per-request HTTP client. Redirects and transport retries are disabled. Deploy an independent outbound firewall denying private networks, metadata routes and platform hosts. SMTP and JDBC endpoints are operator configuration and require network isolation. Grant only the necessary operations on customers(id,email) in a separate PostgreSQL database. No workflow can submit SQL. The sample database is disposable. Never provide production secrets to the demo stack.

AES-GCM uses a random nonce and binds owner, credential ID and destination as authenticated data. MASTER_KEY is a Base64-encoded 32-byte key. KEY_ID defaults to v1. For rotation configure a new key and ID together, supply prior keys in OLD_KEYS as comma-separated id:base64 pairs, and rotate each secret through the credential manager. Retain old keys securely for backups. Never log them.

Treat all node input, output and prompt text as sensitive. The server rejects common secret-bearing fields and strips bearer echoes and sensitive object keys from HTTP responses. Arbitrary unlabelled secrets cannot reliably be identified. Only use credential references. Restrict access to the database, backups, local Docker engine and logs. A production review must include ingress limits on every path, dependency scanning, independent egress enforcement and retention of business payloads.

## Production profile

Combine production with api or worker. Startup checks the runtime database privileges and rejects demo mode, insecure cookies, and missing, writable or mismatched DB_PASSWORD, MASTER_KEY or METRICS_TOKEN files under /run/forge. Keep the migration account separate. Worker-only instances restrict HTTP to management routes. Production disables API documentation.

For projected credentials, set CONNECTOR_SECRET_DIR to a trusted read-only directory on every replica. Supply secretRef as an alias of 1–80 ASCII letters, digits, underscores or hyphens. Place the value under `<owner UUID>/<destination>/<alias>`. The database stores the encrypted alias. Resolution reads the current file on use and rejects symlink paths below the root, empty values and files over 16 KiB. Restrict write access to the projection service. The local TLS lab uses generated values and a private network with no external provider access.

## Session and audit operations

Login checks the password version under a shared account lock after password verification. Refresh locks the account before rotating a session. Password replacement takes an exclusive lock before revocation. Logout invalidates the presented access or refresh token even if a browser lost one cookie.

Credential create, rotate and delete events commit in the same transaction as the mutation. Audit entries contain the credential ID and action. Use the administrator audit endpoint for paged inspection. IDs are assigned before commit, so overlap polls and deduplicate by ID when exporting live data. For a complete point-in-time export take a database snapshot. Configure an independent append-only sink and retention before a production rollout.

The optional local ArtifactStore adapter uses ARTIFACT_DIR, an absolute, private directory writable only by the service. The adapter uses owner and object UUIDs, an exact length check, temporary files and atomic publication. ARTIFACT_MAX_BYTES defaults to 64 MiB per file. Use an encrypted volume with filesystem quotas and backups. The adapter is internal and does not publish an upload route or automatically move JSON checkpoints. All replicas must share a filesystem with atomic move support when using it.
