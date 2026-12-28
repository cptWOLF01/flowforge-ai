#!/bin/sh
set -eu
db="restore_check_$$"
archive="/tmp/$db.dump"
createdb -U forge "$db"
trap 'dropdb -U forge "$db"; rm -f "$archive"' EXIT
pg_dump -U forge -Fc -f "$archive" forge
pg_restore -U forge --exit-on-error --no-owner -d "$db" "$archive"
psql -U forge -d "$db" -v ON_ERROR_STOP=1 -c "select count(*) as restored_versions from workflow_versions" -c "select count(*) as restored_nodes from node_executions"
exit 0
