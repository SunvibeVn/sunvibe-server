#!/usr/bin/env bash
# Rehearses a rotation of the ID card keys with made-up data, on containers of its own (SV-223; scripts/ops/README.md
# section 15).
#
#   rehearse-key-rotation.sh --image <api image>
#
# Starts the API image on an empty PostgreSQL with a first pair of keys, signs up made-up accounts with made-up ID card
# numbers and puts one of them into the form of before values named their key. Then it follows section 15: new keys active,
# the old ones retired and the rotation on until nothing remains; then the old keys taken away. After every step the
# accounts still sign in and a number in use is still refused. Last, it starts the API without the key of the stored
# numbers, shows what that breaks, and puts the key back. Prints one line per step with its seconds; exits 1 at the first
# step that fails (2 on a bad command line).
# It creates one compose project named sunvibe-key-rehearsal-<time>, whatever COMPOSE_PROJECT_NAME says, with the API on
# a free port of 127.0.0.1, and removes that project, its volume and its temporary folder at the end, also after a
# failure. It reads no env file of an environment and touches no other container; mail and SMS go nowhere. Every key is
# random and dies with the run. The API runs with the profile dev: only there may an account sign up by phone, the one
# way to store an ID card number today.
# -E: a step that fails inside a function is reported too
set -Eeuo pipefail
umask 077

usage() {
  sed -n '5,5p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}
image=""
while [ $# -gt 0 ]; do
  case "$1" in
    --image) [ $# -ge 2 ] || usage; image="$2"; shift 2 ;;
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

project="sunvibe-key-rehearsal-$(date -u +%Y%m%d%H%M%S)-$$"
export COMPOSE_PROJECT_NAME="$project"
taken="$(docker volume ls -q --filter "label=com.docker.compose.project=$project")"
[ -z "$taken" ] || fail "the project $project exists"
work="$(mktemp -d)"
compose="$work/compose.yaml"
env_file="$work/rehearsal.env"
dc() { docker compose -p "$project" -f "$compose" --env-file "$env_file" "$@"; }
cleanup() {
  if [ -f "$compose" ] && [ -f "$env_file" ]; then
    dc down -v --remove-orphans --timeout 5 > /dev/null 2>&1 || echo "could not remove the project $project" >&2
  fi
  rm -rf "$work"
}
trap cleanup EXIT
trap 'exit 130' INT TERM
trap 'echo "FAIL at line $LINENO of rehearse-key-rotation.sh, after the last PASS above" >&2' ERR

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
    mem_limit: 512m
    security_opt: ["no-new-privileges:true"]
  api:
    image: $image
    env_file: [./rehearsal.env]
    environment:
      SPRING_PROFILES_ACTIVE: dev
      AUTH_PHONE_MODE: "on"
      SMS_PROVIDER: log
      REGISTRATION_REQUIRE_PHONE_VERIFICATION: "false"
      APP_SECURITY_RATELIMIT_ENABLED: "false"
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

sql() {
  # shellcheck disable=SC2016
  dc exec -T postgres sh -c 'psql -X -q -At -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" "$@"' psql "$@"
}
new_key() { openssl rand -base64 32 | tr -d '\r\n'; }
# Writes one line of the env file; the value goes through the environment, not a command line
put() {
  NAME="$1" VALUE="$2" awk 'BEGIN { name = ENVIRON["NAME"]; line = name "=" ENVIRON["VALUE"] }
    index($0, name "=") == 1 { if (!done) print line; done = 1; next } { print } END { if (!done) print line }' \
    "$env_file" > "$work/next.env"
  mv -f "$work/next.env" "$env_file"
}
base=""
status() { curl -sS -o /dev/null -w '%{http_code}' --max-time 20 "$@" 2> /dev/null || true; }
# The logs of every start, for the check at the end: a new container drops those of the one before
keep_logs() { dc logs --no-color api >> "$work/api.log" 2>&1 || true; }
# Every stored form of the numbers so far, for the same check
keep_values() {
  sql -c "SELECT v FROM users, unnest(ARRAY[id_card_number, id_card_number_hash]) v WHERE v <> ''" >> "$work/values"
}
start_api() {
  keep_logs
  dc up -d --no-build --force-recreate --timeout 10 api > /dev/null 2>&1 || fail "the API container does not start"
  base="http://$(dc port api 8081 | tr -d '\r')"
  for _ in $(seq 1 240); do
    [ "$(status "$base/api/v1/public/provinces")" != 200 ] || return 0
    [ -n "$(dc ps -q --status running api)" ] || break
    sleep 1
  done
  dc logs --tail 40 api >&2 || true
  fail "the API does not answer"
}
post() {
  local path="$1"
  shift
  status -H 'Content-Type: application/json' --data @- "$@" "$base$path"
}
# sign_up <phone> <ID card number>: prints the status
sign_up() {
  printf '{"fullName":"Made-up person","username":"%s","idCardNumber":"%s","password":"%s","confirmPassword":"%s"}' \
    "$1" "$2" "$password" "$password" | post /api/v1/auth/registration
}
sign_in() { printf '{"username":"%s","password":"%s"}' "$1" "$password" | post /api/v1/auth/login; }
# The rows of each key, one "<purpose> <key id> <rows>" per line
usage_now() { sql -f - < "$root/scripts/ops/id-card-key-usage.sql" | tr -d '\r' | awk -F'|' '{ print $1, $2, $3 + $4 }' | sort; }
rows_of() { usage_now | awk -v purpose="$1" -v id="$2" '$1 == purpose && $2 == id { n = $3 } END { print n + 0 }'; }
# The ids of the active keys, from the line the API writes when it starts
active_ids() {
  dc logs --no-color api | tr -d '\r' \
    | sed -n 's/.*ID_CARD_KEYS encryption active=\([0-9a-f]\{8\}\) .* index active=\([0-9a-f]\{8\}\) .*/\1 \2/p' | tail -1
}
phones=(0912000001 0912000002 0912000003)
numbers=(001000000001 001000000002 001000000003)
all_work() {
  local i
  for i in "${!phones[@]}"; do
    [ "$(sign_in "${phones[$i]}")" = 200 ] || fail "account $((i + 1)) does not sign in"
    [ "$(sign_up 0912000099 "${numbers[$i]}")" = 400 ] || fail "the number of account $((i + 1)) is not refused"
  done
}

password="Aa1!$(openssl rand -hex 12 | tr -d '\r\n')"
old_key="$(new_key)" old_index="$(new_key)" next_key="$(new_key)" next_index="$(new_key)" other_key="$(new_key)" other_index="$(new_key)"

step
put ID_CARD_CRYPTO_KEY "$old_key"
put ID_CARD_CRYPTO_INDEX_KEY "$old_index"
start_api
for i in "${!phones[@]}"; do
  [ "$(sign_up "${phones[$i]}" "${numbers[$i]}")" = 201 ] || fail "made-up account $((i + 1)) does not sign up"
done
# Account 1 into the form of before values named their key: the bare base64, and the hash in hex
sql > /dev/null <<'SQL'
UPDATE users SET id_card_number = split_part(id_card_number, '.', 3),
  id_card_number_hash = encode(decode(translate(split_part(id_card_number_hash, '.', 3), '-_', '+/') || '=', 'base64'), 'hex')
WHERE username = '0912000001';
SQL
read -r old_id old_index_id <<< "$(active_ids)"
[ -n "$old_index_id" ] || fail "the API names no active key when it starts"
[ "$(rows_of encryption "$old_id")" = 2 ] && [ "$(rows_of index "$old_index_id")" = 2 ] \
  && [ "$(rows_of encryption untagged)" = 1 ] && [ "$(rows_of index untagged)" = 1 ] || fail "the rows are not under the first keys"
all_work
keep_values
pass "first keys: three made-up accounts with a number, one of them in the old form; they sign in, their numbers are refused"

step
put ID_CARD_CRYPTO_KEY "$next_key"
put ID_CARD_CRYPTO_INDEX_KEY "$next_index"
put ID_CARD_CRYPTO_RETIRED_KEYS "$old_key"
put ID_CARD_CRYPTO_RETIRED_INDEX_KEYS "$old_index"
put ID_CARD_CRYPTO_ROTATION_ENABLED true
put ID_CARD_CRYPTO_ROTATION_INTERVAL 1s
start_api
read -r next_id next_index_id <<< "$(active_ids)"
[ "$next_id" != "$old_id" ] && [ "$next_index_id" != "$old_index_id" ] || fail "the new keys are not active"
[ "$(sign_up 0912000004 001000000004)" = 201 ] || fail "nobody can sign up under the new keys"
[ "$(rows_of encryption "$next_id")" -ge 1 ] || fail "a new number is not under the new key"
phones+=(0912000004)
numbers+=(001000000004)
for _ in $(seq 1 60); do
  # Not grep -q: it would stop reading, and pipefail would call the broken pipe a failure
  if dc logs --no-color api | grep 'ID_CARD_KEY_ROTATION .*remaining=0 passEnded=true' > /dev/null; then break; fi
  sleep 1
done
[ "$(usage_now)" = "$(printf 'encryption %s 4\nindex %s 4' "$next_id" "$next_index_id")" ] || fail "rows are left under the old keys"
all_work
pass "new keys active, old keys retired, rotation on: every row is under the new keys; old and new accounts sign in"

step
put ID_CARD_CRYPTO_ROTATION_ENABLED false
put ID_CARD_CRYPTO_RETIRED_KEYS ""
put ID_CARD_CRYPTO_RETIRED_INDEX_KEYS ""
start_api
all_work
pass "old keys taken away: all accounts sign in, their numbers are refused"

step
put ID_CARD_CRYPTO_KEY "$other_key"
put ID_CARD_CRYPTO_INDEX_KEY "$other_index"
start_api
[ "$(sign_in 0912000001)" = 500 ] || fail "an account whose key is missing signs in"
[ "$(rows_of encryption "$next_id")" = 4 ] || fail "the start without the key changed the rows"
pass "the key of the stored numbers missing: those accounts cannot sign in, the rows are unchanged"

step
put ID_CARD_CRYPTO_RETIRED_KEYS "$next_key"
put ID_CARD_CRYPTO_RETIRED_INDEX_KEYS "$next_index"
start_api
all_work
pass "the key put back as a retired one: all accounts sign in, their numbers are refused"

step
keep_logs
dc logs --no-color postgres > "$work/postgres.log" 2>&1
keep_values
[ "$(grep -c 'ID_CARD_KEYS encryption active=' "$work/api.log")" = 5 ] || fail "the log of a start is missing"
for secret in "$old_key" "$old_index" "$next_key" "$next_index" "$other_key" "$other_index" "$password" "${numbers[@]}"; do
  # From stdin, so that no key stands in the list of processes
  if printf '%s\n' "$secret" | grep -qFf - "$work/api.log" "$work/postgres.log"; then fail "a key, a password or a number stands in a log"; fi
done
[ "$(wc -l < "$work/values")" -ge 14 ] || fail "the stored values to look for are missing"
if grep -qFf <(tr -d '\r' < "$work/values") "$work/api.log" "$work/postgres.log"; then fail "a stored value or a hash stands in a log"; fi
pass "no key, password, number, stored value or hash in the logs: $(cat "$work/api.log" "$work/postgres.log" | wc -l | tr -d ' ') lines of the API and PostgreSQL"

echo "PASS rehearsal of $image with $postgres_image"
