-- All writes, including recovery and operator-initiated transitions, share the same guard.
create function check_state_transition() returns trigger language plpgsql as $$
declare legal boolean;
begin
 if old.status = new.status then return new; end if;
 if tg_table_name = 'workflow_executions' then
   legal := case old.status
   when 'QUEUED' then new.status in ('RUNNING','PAUSED','CANCELLED')
   when 'RUNNING' then new.status in ('WAITING','PAUSED','SUCCEEDED','FAILED','CANCELLED','NEEDS_REVIEW')
   when 'WAITING' then new.status in ('RUNNING','PAUSED','CANCELLED','NEEDS_REVIEW')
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
   when 'NEEDS_REVIEW' then new.status = 'READY'
   when 'SKIPPED' then new.status = 'PENDING'
   else false end;
 else
   legal := old.status <> 'ARCHIVED' and new.status <> 'DRAFT' and (new.status <> 'ACTIVE' or new.published is not null);
 end if;
 if not legal then raise exception 'Invalid transition in % from % to %',tg_table_name,old.status,new.status; end if;
 return new;
end $$;
create trigger state_change before update of status on workflow_executions for each row execute function check_state_transition();
create trigger state_change before update of status on node_executions for each row execute function check_state_transition();
create trigger state_change before update of status on workflows for each row execute function check_state_transition();
