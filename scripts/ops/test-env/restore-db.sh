#!/usr/bin/env bash
# Restore one dump of backup-db.sh (SV-219; scripts/ops/README.md "Test environment on one VM").
#
#   restore-db.sh -f <compose-file> --env-file <env-file> --dump <file> [--db <name>] [--keep] [--compare <fingerprint>]
#   restore-db.sh -f <compose-file> --env-file <env-file> --dump <file> --into-empty-live [--compare <fingerprint>]
#
# Use only a dump you trust: pg_restore runs its SQL as the superuser of the database server. When <file>.sha256 is there,
# the dump must match it.
#
# The first form restores <file> (a pg_dump -Fc dump, such as /var/backups/sunvibe-test/sunvibe-test-<UTC time>.dump) into
# a NEW database <name> (default restore_check) of the postgres service, through `docker compose exec -T`, as the database
# container's own user (no password on any command line): pg_restore --no-owner --no-privileges --exit-on-error. It prints
# the row count of every table ("<schema>.<table> <rows>", exact counts), then "tables: <n>", and drops the scratch
# database, or keeps it with --keep. It refuses the service's own database and any database that already exists, and a
# failed restore drops the half-restored scratch database (even with --keep) and exits 1.
#
# The second form is the recovery on a new, empty server: it restores into the service's own database, in one transaction,
# and only while that database holds no table and nobody is connected to it (stop the API first). It creates and drops no
# database; a failed restore leaves the database empty. A comparison that fails comes after it: the data is then in place.
#
# --compare: db-fingerprint.sh runs on the restored database and must print exactly the lines of the file, taken with the
# same script from the source while nothing wrote to it. A difference exits 1. Exit 2 is a bad command line.
set -euo pipefail
umask 077

usage() {
  sed -n '4,5p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}

compose_file=""
env_file=""
dump=""
db=""
db_given=0
keep=0
live=0
compare=""
while [ $# -gt 0 ]; do
  case "$1" in
    -f) [ $# -ge 2 ] || usage; compose_file="$2"; shift 2 ;;
    --env-file) [ $# -ge 2 ] || usage; env_file="$2"; shift 2 ;;
    --dump) [ $# -ge 2 ] || usage; dump="$2"; shift 2 ;;
    --db) [ $# -ge 2 ] || usage; db="$2"; db_given=1; shift 2 ;;
    --keep) keep=1; shift ;;
    --into-empty-live) live=1; shift ;;
    --compare) [ $# -ge 2 ] || usage; compare="$2"; shift 2 ;;
    *) usage ;;
  esac
done
[ -n "$compose_file" ] && [ -n "$env_file" ] && [ -n "$dump" ] || usage
if [ "$live" = 1 ]; then
  [ "$db_given" = 0 ] && [ "$keep" = 0 ] || usage
elif [ "$db_given" = 0 ]; then
  db="restore_check"
fi
# The name goes into SQL text in the container: lower-case letters, digits and underscores only
[ "$live" = 1 ] || [[ "$db" =~ ^[a-z][a-z0-9_]{0,40}$ ]] || usage

# A dump of backup-db.sh is a custom-format archive, which starts with PGDMP
if [ ! -f "$dump" ] || [ ! -s "$dump" ] || [ "$(LC_ALL=C head -c 5 -- "$dump")" != "PGDMP" ]; then
  echo "restore-db.sh: $dump is not a pg_dump -Fc dump file" >&2
  exit 1
fi

if [ -f "$dump.sha256" ]; then
  if [ "$(cut -d' ' -f1 < "$dump.sha256")" != "$(sha256sum < "$dump" | cut -d' ' -f1)" ]; then
    echo "restore-db.sh: $dump does not match its checksum file; use another dump" >&2
    exit 1
  fi
else
  echo "restore-db.sh: no $dump.sha256; the dump is not checked against a checksum" >&2
fi
if [ -n "$compare" ] && [ ! -s "$compare" ]; then
  echo "restore-db.sh: no fingerprint in $compare" >&2
  exit 1
fi

# The scripts below run in the container, whose shell expands $POSTGRES_USER and $POSTGRES_DB; $1 is the
# scratch database, or empty for the service's own
# shellcheck disable=SC2016
{
IFS= read -r -d '' check_script <<'SH' || true
if [ "$1" = "$POSTGRES_DB" ]; then echo live; exit 0; fi
n=$(psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Atc "SELECT count(*) FROM pg_database WHERE datname = '$1'") || exit 1
if [ "$n" = 0 ]; then echo free; else echo exists; fi
SH
IFS= read -r -d '' live_state_script <<'SH' || true
# live-state: used (any relation outside the system schemas), sessions (someone else is connected) or empty
psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1 -Atc "SELECT CASE WHEN EXISTS (SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE n.nspname NOT LIKE 'pg\_%' AND n.nspname <> 'information_schema') THEN 'used' WHEN EXISTS (SELECT 1 FROM pg_stat_activity WHERE datname = current_database() AND pid <> pg_backend_pid() AND backend_type = 'client backend') THEN 'sessions' ELSE 'empty' END"
SH
restore_live_script='pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --no-owner --no-privileges --exit-on-error --single-transaction'
create_script='createdb -U "$POSTGRES_USER" "$1"'
restore_script='pg_restore -U "$POSTGRES_USER" -d "$1" --no-owner --no-privileges --exit-on-error'
IFS= read -r -d '' count_script <<'SH' || true
psql -U "$POSTGRES_USER" -d "${1:-$POSTGRES_DB}" -v ON_ERROR_STOP=1 -At -c "SELECT format('%I.%I', table_schema, table_name) || ' ' || (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM %I.%I', table_schema, table_name), false, true, '')))[1]::text FROM information_schema.tables WHERE table_type = 'BASE TABLE' AND table_schema NOT IN ('pg_catalog', 'information_schema') ORDER BY 1"
SH
drop_script='dropdb -U "$POSTGRES_USER" --if-exists "$1"'
}

# pg <script> <database>: runs the script in the postgres container with the database as $1; stdin is the caller's
pg() {
  docker compose -f "$compose_file" --env-file "$env_file" exec -T postgres sh -c "$1" pg "$2"
}

# restore <script> <database>: feeds the dump. Of the errors only pg_restore's and Docker's own lines are shown: DETAIL and
# CONTEXT lines quote row values, and so do some messages, which are cut there
restore() {
  pg "$1" "$2" < "$dump" 2>&1 > /dev/null | sed -n '/^\(pg_restore:\|Error\|service\)/{
    s/: ".*/: (value not shown)/
    s/value ".*" is/value (not shown) is/
    p
  }' >&2
}

# Prints the counts of the restored database, then checks its fingerprint when --compare asks for it
report() {
  local counts actual scratch=()
  if ! counts=$(pg "$count_script" "$db" < /dev/null) || [ -z "$counts" ]; then
    echo "restore-db.sh: restore failed: no table found in $target" >&2
    exit 1
  fi
  echo "restored $dump into $target"
  printf '%s\n' "$counts"
  echo "tables: $(printf '%s\n' "$counts" | grep -c .)"
  [ -n "$compare" ] || return 0
  [ "$live" = 1 ] || scratch=(--db "$db")
  if ! actual=$("$(dirname "${BASH_SOURCE[0]}")/db-fingerprint.sh" -f "$compose_file" --env-file "$env_file" "${scratch[@]}"); then
    echo "restore-db.sh: no fingerprint of $target" >&2
    exit 1
  fi
  if ! diff <(tr -d '\r' < "$compare") <(printf '%s\n' "$actual" | tr -d '\r') >&2; then
    echo "restore-db.sh: $target differs from $compare (< expected, > restored)" >&2
    [ "$live" = 0 ] || echo "restore-db.sh: the restored data is in place; do not start the API on it before the cause is known" >&2
    exit 1
  fi
  echo "$target matches $compare"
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

if [ "$live" = 1 ]; then
  target="the service's own database"
  state=$(pg "$live_state_script" "" < /dev/null) || state=""
  case "$state" in
    empty) ;;
    used) echo "restore-db.sh: $target is not empty; nothing was restored" >&2; exit 1 ;;
    sessions) echo "restore-db.sh: someone is connected to $target; stop the API first" >&2; exit 1 ;;
    *) echo "restore-db.sh: cannot read the state of $target" >&2; exit 1 ;;
  esac
  if ! restore "$restore_live_script" ""; then
    echo "restore-db.sh: restore failed; it ran in one transaction, so $target is still empty" >&2
    exit 1
  fi
  report
  exit 0
fi

target="$db"
if ! state=$(pg "$check_script" "$db" < /dev/null); then
  echo "restore-db.sh: cannot reach the postgres service" >&2
  exit 1
fi
case "$state" in
  free) ;;
  live) echo "restore-db.sh: $db is the live database; pick another --db" >&2; exit 1 ;;
  *) echo "restore-db.sh: database $db already exists; drop it or pick another --db" >&2; exit 1 ;;
esac

if ! pg "$create_script" "$db" < /dev/null; then
  echo "restore-db.sh: could not create $db" >&2
  exit 1
fi
created=1
if ! restore "$restore_script" "$db"; then
  echo "restore-db.sh: restore failed; dropping $db" >&2
  exit 1
fi
report
if [ "$keep" = 1 ]; then
  created=0
  echo "kept $db; drop it with: docker compose -f $compose_file --env-file $env_file exec -T postgres sh -c 'dropdb -U \"\$POSTGRES_USER\" $db'"
else
  pg "$drop_script" "$db" < /dev/null
  created=0
  echo "dropped $db"
fi
