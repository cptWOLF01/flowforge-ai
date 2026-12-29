# Recovery runbook

```mermaid
flowchart TD
 Lost[Lease expires] --> Safe{Read or undispatched write?}
 Safe -->|Yes| Fence[Reclaim with new fence]
 Fence --> Checkpoint[Commit result once]
 Safe -->|No| Review[Needs review]
 Review --> Verify[Check provider records]
 Verify -->|Confirmed absent| Retry[Retry unless cancelling]
 Verify -->|Already applied| Hold[Save confirmed output]
```

A worker commits a dispatch marker before calling a write connector. If it loses its lease after that marker, even a crash just before sending can require review. Stop any remaining sender and verify the delivery key and final outcome with the provider. Leave the run in NEEDS_REVIEW if evidence is inconclusive.

As the run owner, select the affected node and confirm the current attempt. Choose APPLIED with the verified JSON result to continue without sending again. Choose NOT_APPLIED only when the provider confirms no effect occurred and no request is still pending. This authorizes another attempt unless cancellation was requested. Resolve every uncertain node. The service records each decision once and preserves cancellation intent. Cancellation cannot reverse a completed effect. Restarting a terminal run can repeat all its effects.

When five consecutive attempt leases have been consumed without a checkpoint, the next reclaim fails a read or undispatched action and records a dead letter. Normal error routes still apply. Dispatched writes always take the review path first. Check worker health, connection pool timeouts and lease renewal errors before retrying.

### Backup and restore

Run from the repository root. The following avoids binary redirection through PowerShell.

```sh
docker compose exec -T db pg_dump -U forge -Fc -f /tmp/forge.dump forge
docker compose cp db:/tmp/forge.dump ./forge.dump
docker compose exec -T db createdb -U forge forge_recovery
docker compose exec -T db pg_restore -U forge --no-owner --exit-on-error -d forge_recovery /tmp/forge.dump
docker compose exec -T db psql -U forge -d forge_recovery -c "select count(*) from workflow_versions"
```

For an off-host restore copy the archived dump into the new database container first. Store the dump encrypted and back up the master key set independently in a secret manager. Missing keys make existing credentials unusable. Never attach a restored database to live workers until you have inspected outstanding jobs, uncertain writes, active triggers and key access. Isolate restored network egress. Quiesce original workers before cutover.

The automated disposable restore check uses `docker compose exec -T db sh < scripts/verify-restore.sh` in a POSIX shell or `Get-Content -Raw scripts/verify-restore.sh | docker compose exec -T db sh` in PowerShell. The script creates a new database and removes only its own verification copy and temporary dump.
