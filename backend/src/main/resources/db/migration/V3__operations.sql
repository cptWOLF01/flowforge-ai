create index attempt_lookup on node_execution_attempts(run,node);
create index current_sessions on refresh_tokens(renewable);
create index recent_logs on execution_logs(run,id);
create index hook_retention on webhook_deliveries(created);
create index event_retention on execution_events(created);
create index owner_roles on user_roles(owner);
alter table workflow_executions add constraint execution_states check(status in ('QUEUED','RUNNING','WAITING','PAUSING','PAUSED','CANCEL_REQUESTED','CANCELLED','NEEDS_REVIEW','FAILED','SUCCEEDED'));
alter table node_executions add constraint node_states check(status in ('PENDING','READY','RUNNING','RETRY_WAIT','CANCELLED','NEEDS_REVIEW','FAILED','SUCCEEDED','SKIPPED'));
create function reject_version_edits() returns trigger language plpgsql as $$
begin
 raise exception 'Workflow versions are immutable';
end
$$;
create trigger immutable_version before update or delete on workflow_versions for each row execute function reject_version_edits();
