#!/usr/bin/env bash
# Restore one dump of backup-db.sh into a scratch database (SV-219; scripts/ops/README.md "Test environment on one VM").
#
#   restore-db.sh -f <compose-file> --env-file <env-file> --dump <file> [--db <name>] [--keep]
#
# Restores <file> (a pg_dump -Fc dump, such as /var/backups/sunvibe-test/sunvibe-test-<UTC time>.dump) into a NEW database
# <name> (default restore_check) of the postgres service, through `docker compose exec -T`, as the database container's
# own user (no password on any command line): pg_restore --no-owner --no-privileges --exit-on-error. It prints the row
# count of every table ("<schema>.<table> <rows>", exact counts), then "tables: <n>", and drops the scratch database,
# or keeps it with --keep. The count lines are the proof of the restore: run the same query on the source to compare.
# It never touches the live database: it refuses the service's own database and any database that already exists, and a
# failed restore drops the half-restored scratch database (even with --keep) and exits 1. Exit 2 is a bad command line.
set -euo pipefail
umask 077

usage() {
  sed -n '4,4p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}

compose_file=""
env_file=""
dump=""
db="restore_check"
keep=0
while [ $# -gt 0 ]; do
  case "$1" in
    -f) [ $# -ge 2 ] || usage; compose_file="$2"; shift 2 ;;
    --env-file) [ $# -ge 2 ] || usage; env_file="$2"; shift 2 ;;
    --dump) [ $# -ge 2 ] || usage; dump="$2"; shift 2 ;;
    --db) [ $# -ge 2 ] || usage; db="$2"; shift 2 ;;
    --keep) keep=1; shift ;;
    *) usage ;;
  esac
done
[ -n "$compose_file" ] && [ -n "$env_file" ] && [ -n "$dump" ] || usage
# The name goes into SQL text in the container: lower-case letters, digits and underscores only
[[ "$db" =~ ^[a-z][a-z0-9_]{0,40}$ ]] || usage

# A dump of backup-db.sh is a custom-format archive, which starts with PGDMP
if [ ! -f "$dump" ] || [ ! -s "$dump" ] || [ "$(LC_ALL=C head -c 5 -- "$dump")" != "PGDMP" ]; then
  echo "restore-db.sh: $dump is not a pg_dump -Fc dump file" >&2
  exit 1
fi

# The scripts below run in the container, whose shell expands $POSTGRES_USER and $POSTGRES_DB; $1 is the scratch database
IFS= read -r -d '' check_script <<'SH' || true
if [ "$1" = "$POSTGRES_DB" ]; then echo live; exit 0; fi
n=$(psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Atc "SELECT count(*) FROM pg_database WHERE datname = '$1'") || exit 1
if [ "$n" = 0 ]; then echo free; else echo exists; fi
SH
create_script='createdb -U "$POSTGRES_USER" "$1"'
restore_script='pg_restore -U "$POSTGRES_USER" -d "$1" --no-owner --no-privileges --exit-on-error'
IFS= read -r -d '' count_script <<'SH' || true
psql -U "$POSTGRES_USER" -d "$1" -v ON_ERROR_STOP=1 -At -c "SELECT format('%I.%I', table_schema, table_name) || ' ' || (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM %I.%I', table_schema, table_name), false, true, '')))[1]::text FROM information_schema.tables WHERE table_type = 'BASE TABLE' AND table_schema NOT IN ('pg_catalog', 'information_schema') ORDER BY 1"
SH
drop_script='dropdb -U "$POSTGRES_USER" --if-exists "$1"'

# pg <script> <database>: runs the script in the postgres container with the database as $1; stdin is the caller's
pg() {
  docker compose -f "$compose_file" --env-file "$env_file" exec -T postgres sh -c "$1" pg "$2"
}

created=0
cleanup() {
  # Only after a failure: the success paths drop (or keep) the database themselves
  if [ "$created" = 1 ]; then
    if pg "$drop_script" "$db" < /dev/null > /dev/null 2>&1; then
      echo "restore-db.sh: dropped $db" >&2
    else
      echo "restore-db.sh: could not drop $db; drop it by hand" >&2
    fi
  fi
}
trap cleanup EXIT

if ! state=$(pg "$check_script" "$db" < /dev/null); then
  echo "restore-db.sh: cannot reach the postgres service" >&2
  exit 1
fi
case "$state" in
  free) ;;
  live) echo "restore-db.sh: $db is the live database; pick another --db" >&2; exit 1 ;;
  *) echo "restore-db.sh: database $db already exists; drop it or pick another --db" >&2; exit 1 ;;
esac

pg "$create_script" "$db" < /dev/null
created=1
if ! pg "$restore_script" "$db" < "$dump"; then
  echo "restore-db.sh: restore failed; $db is dropped" >&2
  exit 1
fi
if ! counts=$(pg "$count_script" "$db" < /dev/null) || [ -z "$counts" ]; then
  echo "restore-db.sh: restore failed: no table found in $db" >&2
  exit 1
fi

echo "restored $dump into $db"
printf '%s\n' "$counts"
echo "tables: $(printf '%s\n' "$counts" | grep -c .)"
if [ "$keep" = 1 ]; then
  created=0
  echo "kept $db; drop it with: docker compose -f $compose_file --env-file $env_file exec -T postgres sh -c 'dropdb -U \"\$POSTGRES_USER\" $db'"
else
  pg "$drop_script" "$db" < /dev/null
  created=0
  echo "dropped $db"
fi
