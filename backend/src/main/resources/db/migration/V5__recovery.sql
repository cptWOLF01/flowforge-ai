-- A new logical retry must never reuse a fencing token, even on the same worker.
alter table workflow_executions add column cancel_intent boolean not null default false;
create sequence job_fences;
select setval('job_fences',greatest(1,coalesce(max(fence),0)+1),false) from execution_jobs;
alter table execution_jobs add column dispatched_at timestamptz;
-- A lease acquired before this migration might already have performed a write.
update execution_jobs set dispatched_at=now() where lease is not null;
alter table node_execution_attempts add column worker text, add column fence bigint;
create unique index unique_attempt_fence on node_execution_attempts(fence);
create index leased_jobs on execution_jobs(worker,lease) where lease is not null;

create table review_decisions(
 attempt bigint primary key references node_execution_attempts,
 actor uuid not null references users,
 decision text not null check(decision in ('APPLIED','NOT_APPLIED')),
 created timestamptz not null default now()
);
create table request_limits(
 scope text primary key, bucket bigint not null, hits int not null
);
create index rate_expiry on request_limits(bucket);

-- All writes, including recovery and operator-initiated transitions, share the same guard.
create or replace function check_state_transition() returns trigger language plpgsql as $$
declare legal boolean;
begin
 if old.status = new.status then return new; end if;
 if tg_table_name = 'workflow_executions' then
   legal := case old.status
   when 'QUEUED' then new.status in ('RUNNING','PAUSED','CANCELLED')
   when 'RUNNING' then new.status in ('WAITING','PAUSING','PAUSED','SUCCEEDED','FAILED','CANCEL_REQUESTED','CANCELLED','NEEDS_REVIEW')
   when 'PAUSING' then new.status in ('PAUSED','CANCEL_REQUESTED','CANCELLED','NEEDS_REVIEW')
   when 'CANCEL_REQUESTED' then new.status in ('CANCELLED','NEEDS_REVIEW')
   when 'WAITING' then new.status in ('RUNNING','PAUSED','CANCEL_REQUESTED','CANCELLED','NEEDS_REVIEW')
   when 'PAUSED' then new.status in ('RUNNING','CANCELLED','NEEDS_REVIEW')
   when 'NEEDS_REVIEW' then new.status in ('RUNNING','CANCELLED')
   when 'FAILED' then new.status = 'RUNNING'
   else false end;
 elsif tg_table_name = 'node_executions' then
   legal := case old.status
   when 'PENDING' then new.status in ('READY','SKIPPED','CANCELLED')
   when 'READY' then new.status in ('RUNNING','CANCELLED')
   when 'RUNNING' then new.status in ('SUCCEEDED','RETRY_WAIT','FAILED','NEEDS_REVIEW','CANCELLED')
   when 'RETRY_WAIT' then new.status in ('RUNNING','CANCELLED')
   when 'FAILED' then new.status = 'READY'
   when 'NEEDS_REVIEW' then new.status in ('READY','SUCCEEDED','CANCELLED')
   when 'SKIPPED' then new.status = 'PENDING'
   else false end;
 else
   legal := old.status <> 'ARCHIVED' and new.status <> 'DRAFT' and (new.status <> 'ACTIVE' or new.published is not null);
 end if;
 if not legal then raise exception 'Invalid transition in % from % to %',tg_table_name,old.status,new.status; end if;
 return new;
end $$;
