\set ON_ERROR_STOP on
begin;
set local role forge_runtime;
do $$
begin
 if not row_security_active('user_roles') or has_table_privilege('review_decisions','UPDATE,DELETE,TRUNCATE') or
    has_schema_privilege('public','CREATE') or has_table_privilege('workflow_versions','UPDATE') or
    has_table_privilege('audit_logs','DELETE') or has_table_privilege('flyway_schema_history','UPDATE')
 then raise exception 'Runtime role has privileged grants'; end if;
 begin
   insert into user_roles(owner,role) select id,'ADMIN' from users limit 1;
   raise exception 'Admin assignment was accepted';
 exception when insufficient_privilege then null;
 end;
 begin
   delete from audit_logs where false;
   raise exception 'Audit deletion allowed';
 exception when insufficient_privilege then null;
 end;
 begin
   update workflow_versions set version=version where false;
   raise exception 'Version updates allowed';
 exception when insufficient_privilege then null;
 end;
end $$;
rollback;
