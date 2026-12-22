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
# It creates one compose project named sunvibe-rehearsal-<time>, with the API on a free port of 127.0.0.1, and removes that
# project, its volume and its temporary folder at the end, also after a failure. It reads no env file and touches no other
# container; mail goes nowhere. Every secret is random and dies with the run.
set -euo pipefail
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

work="$(mktemp -d)"
project="sunvibe-rehearsal-$(date -u +%Y%m%d%H%M%S)"
compose="$work/compose.yaml"
env_file="$work/rehearsal.env"
files=(-f "$compose" --env-file "$env_file")
dc() { docker compose "${files[@]}" "$@"; }
cleanup() {
  if [ -f "$compose" ] && [ -f "$env_file" ]; then
    dc down -v --remove-orphans --timeout 5 > /dev/null 2>&1 || echo "could not remove the project $project" >&2
  fi
  rm -rf "$work"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

started=0
step() { started=$(date +%s%3N); }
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
if "$here/restore-db.sh" "${files[@]}" --dump "$dump" --into-empty-live > /dev/null 2>&1; then
  fail "a database with data was restored over"
fi
# A dump cut short, first with its checksum file and then without: refused, or failed with the scratch database dropped
mkdir "$work/damaged"
head -c $(( $(wc -c < "$dump") * 2 / 3 )) "$dump" > "$work/damaged/cut.dump"
cp "$dump.sha256" "$work/damaged/cut.dump.sha256"
if "$here/restore-db.sh" "${files[@]}" --dump "$work/damaged/cut.dump" > /dev/null 2>&1; then fail "a cut dump was taken"; fi
rm "$work/damaged/cut.dump.sha256"
if "$here/restore-db.sh" "${files[@]}" --dump "$work/damaged/cut.dump" > /dev/null 2>&1; then fail "a cut dump was restored"; fi
[ "$(sql -c "SELECT count(*) FROM pg_database WHERE datname = 'restore_check'" | tr -d '\r')" = 0 ] \
  || fail "a failed restore left its scratch database"
pass "refused: a database with data, a damaged dump, a dump cut short"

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
start_api
"$here/db-fingerprint.sh" "${files[@]}" > "$work/after.txt"
[ "$(grep flyway_schema_history "$work/after.txt")" = "$(grep flyway_schema_history "$work/source.txt")" ] \
  || fail "the start after the restore changed the migration history"
sign_in
pass "recover: the API starts on the restored database, runs no migration, and the seeded account signs in"

step
[ "$(roles_status)" = 403 ] || fail "the account reads roles before the grant"
grant="$root/scripts/ops/grant-first-super-admin.sql"
sql -v email=e2e.customer@sunvibe.test -f - < "$grant" > "$work/shown.txt" 2> /dev/null
id="$(cut -d'|' -f1 < "$work/shown.txt" | tr -d '\r')"
sql -v email=e2e.customer@sunvibe.test -v confirm="$id" -f - < "$grant" > /dev/null
if sql -v email=e2e.sale@sunvibe.test -f - < "$grant" > /dev/null 2>&1; then fail "a second first administrator was accepted"; fi
sign_in
[ "$(roles_status)" = 200 ] || fail "the first administrator cannot read roles"
pass "first administrator: granted once, a second one refused, the staff API answers 200 after a new sign-in (403 before)"

echo "PASS rehearsal of $image with $postgres_image"
