#!/usr/bin/env bash
# Prints what a database holds, one line per table, to compare a restore with its source (SV-219).
#
#   db-fingerprint.sh -f <compose-file> --env-file <env-file> [--db <name>]
#
# Runs db-fingerprint.sql in the postgres service through `docker compose exec -T`, as the database container's own user,
# on its own database or on <name>. Read only, one snapshot. It prints counts and checksums, never a row value. Two
# databases with the same lines hold the same rows; take the source's while nothing writes to it (the API stopped), or it
# differs from a dump made a moment earlier. It reads every row of every table.
set -euo pipefail

usage() {
  sed -n '4,4p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}

compose_file=""
env_file=""
db=""
while [ $# -gt 0 ]; do
  case "$1" in
    -f) [ $# -ge 2 ] || usage; compose_file="$2"; shift 2 ;;
    --env-file) [ $# -ge 2 ] || usage; env_file="$2"; shift 2 ;;
    --db) [ $# -ge 2 ] && [[ "$2" =~ ^[a-z][a-z0-9_]{0,40}$ ]] || usage; db="$2"; shift 2 ;;
    *) usage ;;
  esac
done
[ -n "$compose_file" ] && [ -n "$env_file" ] || usage

sql="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/db-fingerprint.sql"
# The variables are the container's own, expanded by its shell; $1 is the database, or empty for the service's own
# shellcheck disable=SC2016
if ! lines=$(docker compose -f "$compose_file" --env-file "$env_file" exec -T postgres \
    sh -c 'psql -X -q -At -U "$POSTGRES_USER" -d "${1:-$POSTGRES_DB}" -f -' fingerprint "$db" < "$sql") \
    || [ -z "$lines" ]; then
  echo "db-fingerprint.sh: no fingerprint; is the postgres service running?" >&2
  exit 1
fi
printf '%s\n' "$lines"
