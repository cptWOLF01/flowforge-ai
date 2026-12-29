\set ON_ERROR_STOP on
\getenv runtime_password FORGE_RUNTIME_PASSWORD
begin;
select 'create role forge_runtime login' where not exists (select from pg_roles where rolname='forge_runtime') \gexec
alter role forge_runtime nosuperuser nocreatedb nocreaterole noinherit noreplication nobypassrls password :'runtime_password';
revoke create on schema public from public;
revoke create,temporary on database forge from public;
grant connect on database forge to forge_runtime;
grant usage on schema public to forge_runtime;
grant usage on all sequences in schema public to forge_runtime;
grant select on roles to forge_runtime;
grant select,insert on user_roles,workflow_versions,review_decisions,audit_logs,dead_letter_jobs to forge_runtime;
grant select,insert,update on users,workflows,workflow_executions,node_executions,node_execution_attempts to forge_runtime;
grant select,insert,update,delete on refresh_tokens,credentials,execution_jobs,execution_events,execution_logs,webhook_endpoints,webhook_deliveries,workflow_schedules,workflow_templates,idempotency_records,request_limits to forge_runtime;
select format('grant select,insert,update,delete on %I to forge_runtime',tablename)
from pg_tables where schemaname='public' and left(tablename,5)='qrtz_' \gexec
alter table user_roles enable row level security;
drop policy if exists read_roles on user_roles;
drop policy if exists register_user on user_roles;
create policy read_roles on user_roles for select to forge_runtime using (true);
create policy register_user on user_roles for insert to forge_runtime with check (role='USER');
commit;
