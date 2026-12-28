# Recovery runbook

```mermaid
flowchart TD
 Lost[Lease expires] --> Safe{Safe read?}
 Safe -->|Yes| Fence[Reclaim with new fence]
 Fence --> Checkpoint[Commit result once]
 Safe -->|No| Review[Needs review]
 Review --> Verify[Check provider records]
 Verify -->|Confirmed absent| Retry[Explicit retry]
 Verify -->|Already applied| Hold[Do not resend]
```

Review the run, provider record and delivery key before retrying any mutation. If an effect happened, reconcile externally. The application does not provide an operator override that marks a remote operation complete. Cancellation cannot undo a payment, message, issue or write.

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
