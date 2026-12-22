#!/usr/bin/env bash
# Rehearses the loss of the database with made-up data, on containers of its own (SV-219, SV-142; scripts/ops/README.md
# section 14).
#
#   rehearse-restore.sh --image <api image> [--audit-rows <n>]
#
# Migrates an empty PostgreSQL by starting the API image, seeds made-up accounts and leads (scripts/dev) and <n> audit
# rows (default 200000), takes a fingerprint and a backup, restores it into a scratch database, removes the database with
# its volume, restores into a new empty one, compares, starts the API again, signs in, and grants the first administrator.
# It also shows that the scripts refuse a damaged dump and a database in use. Prints one line per step with its seconds;
# exits 1 at the first step that fails (2 on a bad command line).
# It creates one compose project named sunvibe-rehearsal-<time>, whatever COMPOSE_PROJECT_NAME says, with the API on a free
# port of 127.0.0.1, and removes that project, its volume and its temporary folder at the end, also after a failure. It
# refuses to start when a volume of that project exists. It reads no env file of an environment and touches no other
# container; mail goes nowhere. Every secret is random and dies with the run.
# -E: a step that fails inside a function is reported too
set -Eeuo pipefail
umask 077

usage() {
  sed -n '5,5p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}
image=""
audit_rows=200000
while [ $# -gt 0 ]; do
  case "$1" in
    --image) [ $# -ge 2 ] || usage; image="$2"; shift 2 ;;
    --audit-rows) [ $# -ge 2 ] && [[ "$2" =~ ^[0-9]{1,8}$ ]] || usage; audit_rows="$2"; shift 2 ;;
    *) usage ;;
  esac
done
[ -n "$image" ] || usage

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "$here/../../.." && pwd)"
fail() {
  echo "FAIL $*" >&2
  exit 1
}
docker image inspect -f '{{.Id}}' "$image" > /dev/null 2>&1 || fail "no image $image on this machine"
postgres_image="$(sed -n 's/^ *image: \(postgres:.*\)$/\1/p' "$root/docker/test-env/compose.yaml" | tr -d '\r')"
[ -n "$postgres_image" ] || fail "no postgres image in docker/test-env/compose.yaml"

project="sunvibe-rehearsal-$(date -u +%Y%m%d%H%M%S)-$$"
# Compose prefers this variable to the name in the file, and the clean-up removes volumes: it must be this run's project,
# also for the scripts called below
export COMPOSE_PROJECT_NAME="$project"
taken="$(docker volume ls -q --filter "label=com.docker.compose.project=$project")"
[ -z "$taken" ] || fail "the project $project exists"
work="$(mktemp -d)"
compose="$work/compose.yaml"
env_file="$work/rehearsal.env"
files=(-f "$compose" --env-file "$env_file")
dc() { docker compose -p "$project" "${files[@]}" "$@"; }
cleanup() {
  if [ -f "$compose" ] && [ -f "$env_file" ]; then
    dc down -v --remove-orphans --timeout 5 > /dev/null 2>&1 || echo "could not remove the project $project" >&2
  fi
  # The volumes of set-aside-db.sh belong to no project
  docker volume ls -q --filter "name=^${project}_pgdata_lost_" | tr -d '\r' | while read -r volume; do
    docker volume rm "$volume" > /dev/null
  done || echo "could not remove a set-aside volume of $project" >&2
  rm -rf "$work"
}
trap cleanup EXIT
trap 'exit 130' INT TERM
trap 'echo "FAIL at line $LINENO of rehearse-restore.sh, after the last PASS above" >&2' ERR

started=0
step() { started=$(date +%s%3N); }
# refused <text> <command...>: the command fails, and for the reason that <text> names
refused() {
  local reason="$1" said
  shift
  if said="$("$@" 2>&1 > /dev/null)"; then fail "not refused: $reason"; fi
  grep -qF -- "$reason" <<< "$said" || fail "refused for another reason than: $reason"
}
pass() {
  local ms=$(( $(date +%s%3N) - started ))
  printf 'PASS %4d.%01d s  %s\n' $((ms / 1000)) $((ms % 1000 / 100)) "$*"
}

"$here/gen-secrets.sh" "$env_file" < /dev/null > /dev/null
cat > "$compose" <<YAML
name: $project
services:
  postgres:
    image: $postgres_image
    environment:
      POSTGRES_DB: \${POSTGRES_DB}
      POSTGRES_USER: \${POSTGRES_USER}
      POSTGRES_PASSWORD: \${POSTGRES_PASSWORD}
    volumes: [pgdata:/var/lib/postgresql/data]
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -h 127.0.0.1 -U \"\$\$POSTGRES_USER\" -d \"\$\$POSTGRES_DB\""]
      interval: 1s
      timeout: 5s
      retries: 60
    mem_limit: 1g
    security_opt: ["no-new-privileges:true"]
  api:
    image: $image
    env_file: [./rehearsal.env]
    environment:
      TZ: Asia/Ho_Chi_Minh
      JAVA_TOOL_OPTIONS: -Xmx768m
      # Mail goes nowhere: port 9 of the container itself, with a login of no account
      MAIL_HOST: 127.0.0.1
      MAIL_PORT: "9"
      MAIL_USERNAME: rehearsal
      MAIL_PASSWORD: rehearsal
    depends_on:
      postgres: { condition: service_healthy }
    ports: ["127.0.0.1::8081"]
    mem_limit: 1536m
    read_only: true
    tmpfs: ["/tmp:size=256m"]
    cap_drop: [ALL]
    security_opt: ["no-new-privileges:true"]
volumes:
  pgdata:
YAML

# psql in the postgres container on the service's own database; the arguments are psql's, stdin is the caller's
sql() {
  # shellcheck disable=SC2016
  dc exec -T postgres sh -c 'psql -X -q -At -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" "$@"' psql "$@"
}
base=""
status() { curl -sS -o /dev/null -w '%{http_code}' --max-time 20 "$@" 2> /dev/null || true; }
start_api() {
  dc up -d --no-build api > /dev/null 2>&1 || fail "the API container does not start"
  base="http://$(dc port api 8081 | tr -d '\r')"
  for _ in $(seq 1 240); do
    [ "$(status "$base/api/v1/public/provinces")" != 200 ] || return 0
    [ -n "$(dc ps -q --status running api)" ] || break
    sleep 1
  done
  dc logs --tail 40 api >&2 || true
  fail "the API does not answer"
}
# Signs the made-up administrator-to-be in; the access token goes into a variable and is never printed
token=""
sign_in() {
  token="$(printf '{"email":"e2e.customer@sunvibe.test","password":"%s"}' "$password" \
    | curl -sS --max-time 20 -H 'Content-Type: application/json' --data @- "$base/api/v1/auth/login" \
    | sed -n 's/.*"accessToken" *: *"\([^"]*\)".*/\1/p')"
  [ -n "$token" ] || fail "the sign-in of the seeded account is refused"
}
roles_status() {
  printf 'header = "Authorization: Bearer %s"\n' "$token" \
    | curl -sS -o /dev/null -w '%{http_code}' --max-time 20 -K - "$base/api/v1/staff/users/01JE2EACCT0000000000000001/roles"
}

step
start_api
pass "migrate an empty database: the API starts and answers"

step
password="$(openssl rand -hex 16 | tr -d '\r\n')"
sql -v target=local -v customer_password="$password" -v sale_password="$password" -v leader_password="$password" \
  -v admin_password="$password" -f - < "$root/scripts/dev/seed-e2e-accounts.sql" > /dev/null
sql -v target=local -f - < "$root/scripts/dev/seed-e2e-owner-leads.sql" > /dev/null
sql -v rows="$audit_rows" -f - > /dev/null <<'SQL'
INSERT INTO auth_audit_events (id, event_type, user_id, details, ip_address, user_agent, occurred_at)
SELECT g, 'LOGIN_FAILED', NULL, 'made-up row ' || md5(g::text), '203.0.113.' || g % 250, 'rehearsal', now() - g * interval '1 second'
FROM generate_series(1, :rows) g;
SQL
sign_in
pass "seed made-up accounts, leads and $audit_rows audit rows; the seeded account signs in"

step
dc stop --timeout 30 api > /dev/null 2>&1
"$here/db-fingerprint.sh" "${files[@]}" > "$work/source.txt"
size="$(sql -c 'SELECT pg_database_size(current_database())')"
rows="$(awk '$1 == "table" { rows += $3; tables += 1 } END { print tables " tables, " rows " rows" }' "$work/source.txt")"
pass "stop the API and take the fingerprint: $rows, database $((${size//[^0-9]/} / 1048576)) MiB"

step
"$here/backup-db.sh" "${files[@]}" --dir "$work/backups" --prefix rehearsal > /dev/null
dump="$(find "$work/backups" -name '*.dump')"
pass "back up: $(wc -c < "$dump" | tr -d ' ') bytes"

step
"$here/check-backups.sh" --dir "$work/backups" --prefix rehearsal --max-age-hours 1 > /dev/null
pass "the backup is recent and matches its checksum"

step
"$here/restore-db.sh" "${files[@]}" --dump "$dump" --compare "$work/source.txt" > /dev/null
pass "restore into a scratch database: the same fingerprint"

step
restore=("$here/restore-db.sh" "${files[@]}" --dump)
live="$(sql -c 'SELECT current_database()' | tr -d '\r')"
refused "is not empty" "${restore[@]}" "$dump" --into-empty-live
refused "is the live database" "${restore[@]}" "$dump" --db "$live"
sql -c 'CREATE DATABASE taken_name'
refused "already exists" "${restore[@]}" "$dump" --db taken_name
# A dump cut short: refused by its checksum file, and without one the restore fails and drops the scratch database
mkdir "$work/damaged"
head -c $(( $(wc -c < "$dump") * 2 / 3 )) "$dump" > "$work/damaged/cut.dump"
cp "$work/damaged/cut.dump" "$work/damaged/no-checksum.dump"
cp "$dump.sha256" "$work/damaged/cut.dump.sha256"
refused "does not match its checksum file" "${restore[@]}" "$work/damaged/cut.dump"
refused "restore failed; dropping restore_check" "${restore[@]}" "$work/damaged/no-checksum.dump"
[ "$(sql -c "SELECT count(*) FROM pg_database WHERE datname = 'restore_check'" | tr -d '\r')" = 0 ] \
  || fail "a failed restore left its scratch database"
pass "refused, each for its reason: the live database with data, its name, a name in use, a dump cut short with and without its checksum"

step
dc down -v --timeout 5 > /dev/null 2>&1
[ -z "$(docker volume ls -q --filter "name=^${project}_pgdata\$")" ] || fail "the volume is still there"
pass "destroy: the containers and the database volume are gone"

step
dc up -d --wait postgres > /dev/null 2>&1
[ "$(sql -c "SELECT count(*) FROM pg_tables WHERE schemaname = 'public'" | tr -d '\r')" = 0 ] || fail "the new database is not empty"
"$here/restore-db.sh" "${files[@]}" --dump "$dump" --into-empty-live --compare "$work/source.txt" > /dev/null
pass "recover: a new PostgreSQL, the dump restored, the same fingerprint"

step
ended="$(sql -f - < "$here/end-sessions.sql" | tr -d '\r')"
[[ "$ended" =~ ^sessions\ removed:\ [1-9][0-9]*$ ]] || fail "the dump brought back no session to end"
[ "$(sql -c 'SELECT count(*) FROM refresh_tokens' | tr -d '\r')" = 0 ] || fail "a session is left"
pass "recover: $ended"

step
start_api
"$here/db-fingerprint.sh" "${files[@]}" > "$work/after.txt"
[ "$(grep flyway_schema_history "$work/after.txt")" = "$(grep flyway_schema_history "$work/source.txt")" ] \
  || fail "the start after the restore changed the migration history"
sign_in
pass "recover: the API starts on the restored database, runs no migration, and the seeded account signs in"

step
[ "$(roles_status)" = 403 ] || fail "the account reads roles before the grant"
grant="$root/scripts/ops/grant-first-super-admin.sql"
# As in section 13 of the runbook: the address goes in on stdin, never on a command line
grant_to() {
  local address="$1"
  shift
  { printf "\\\\set email '%s'\n" "$address"; cat "$grant"; } | sql "$@" -f -
}
grant_to e2e.customer@sunvibe.test > "$work/shown.txt" 2> /dev/null
id="$(cut -d'|' -f1 < "$work/shown.txt" | tr -d '\r')"
grant_to e2e.customer@sunvibe.test -v confirm="$id" > /dev/null
refused "already holds SUPER_ADMIN" grant_to e2e.sale@sunvibe.test
sign_in
[ "$(roles_status)" = 200 ] || fail "the first administrator cannot read roles"
pass "first administrator: granted once, a second one refused, the staff API answers 200 after a new sign-in (403 before)"

step
# What a volume holds, as one checksum
contents() {
  MSYS_NO_PATHCONV=1 docker run --rm --network none -v "$1:/d:ro" --entrypoint sh "$postgres_image" -c \
    'cd /d && find . -type f -exec sha256sum {} + | sort | sha256sum'
}
set_aside() { "$here/set-aside-db.sh" "${files[@]}" 2> /dev/null | tr -d '\r' | sed -n 's/^set .* aside as //p'; }
first="$(set_aside)"
[ -n "$first" ] || fail "the database was not set aside"
before="$(contents "$first")"
dc up -d --wait postgres > /dev/null 2>&1
[ "$(sql -c "SELECT count(*) FROM pg_tables WHERE schemaname = 'public'" | tr -d '\r')" = 0 ] || fail "the new database is not empty"
second="$(set_aside)"
[ -n "$second" ] && [ "$second" != "$first" ] || fail "the second set-aside did not take a volume of its own"
[ "$(contents "$first")" = "$before" ] || fail "the second set-aside changed the first copy"
pass "set a lost database aside twice: an empty one in its place, the first copy unchanged"

echo "PASS rehearsal of $image with $postgres_image"
