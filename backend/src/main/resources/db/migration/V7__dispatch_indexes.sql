create index if not exists runnable_priority on execution_jobs(priority desc,due);
create index if not exists unfinished_workflows on workflow_executions(workflow) where finished is null;
