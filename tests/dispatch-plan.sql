-- Run only in forgecheck. All synthetic rows stay uncommitted.
\set ON_ERROR_STOP on
begin;
insert into users(email,password) values(gen_random_uuid()::text || '@example.test','unused') returning id as tenant \gset
insert into workflows(owner,draft) values(:'tenant','{}') returning id as flow \gset
insert into workflow_versions(workflow,version,definition) values(:'flow',1,'{}');
with sample as (
  insert into workflow_executions(workflow,version,sample,simulation)
  select :'flow',1,'{}',true from generate_series(1,100) returning id
), steps as (
  insert into node_executions(run,node,status) select id,'trigger','READY' from sample returning run,node
)
insert into execution_jobs(run,node) select run,node from steps;
explain (analyze,buffers)
with candidate as materialized (
select j.*,e.sample::text payload,e.simulation,w.owner,v.definition::text graph
from execution_jobs j join workflow_executions e on j.run=e.id
join workflows w on e.workflow=w.id join workflow_versions v on v.workflow=w.id and v.version=e.version
where e.status in ('QUEUED','RUNNING','WAITING') and j.due<=now() and (j.lease is null or j.lease<now())
and w.owner not in (select f.owner from execution_jobs busy join workflow_executions x on x.id=busy.run
  join workflows f on f.id=x.workflow where busy.lease>now() group by f.owner having count(*) >= 4)
order by j.priority desc,j.due limit 1 for update of e,j skip locked
)
select candidate.*, pg_advisory_xact_lock(hashtextextended(owner::text,42)) as owner_lock from candidate;
rollback;
