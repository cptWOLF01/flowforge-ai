#!/bin/sh
set -eu
db="restore_check_$$"
archive="/tmp/$db.dump"
createdb -U forge "$db"
trap 'dropdb -U forge "$db"; rm -f "$archive"' EXIT
pg_dump -U forge -Fc -f "$archive" forge
pg_restore -U forge --exit-on-error --no-owner -d "$db" "$archive"
psql -U forge -d "$db" -v ON_ERROR_STOP=1 <<'SQL'
select count(*) as restored_versions from workflow_versions;
select count(*) as restored_nodes from node_executions;
select count(*) as restored_reviews from review_decisions;
begin;
do $$
begin
  if exists (
    select from execution_jobs j join workflow_executions e on j.run=e.id
    where e.status in ('SUCCEEDED','FAILED','CANCELLED')
  ) then raise exception 'Terminal run still owns work'; end if;
  if exists (
    select from node_executions n where status='NEEDS_REVIEW' and not exists
      (select from node_execution_attempts a where a.run=n.run and a.node=n.node)
  ) then raise exception 'Unresolvable review'; end if;
  if exists (
    select from review_decisions d join node_execution_attempts a on d.attempt=a.id
      join workflow_executions e on e.id=a.run join workflows w on w.id=e.workflow
    where w.owner<>d.actor
  ) then raise exception 'Review owner mismatch'; end if;
  if nextval('job_fences') <= greatest(
    coalesce((select max(fence) from node_execution_attempts),0),
    coalesce((select max(fence) from execution_jobs),0)
  ) then raise exception 'Stale fencing sequence'; end if;
end $$;
rollback;
SQL
exit 0
