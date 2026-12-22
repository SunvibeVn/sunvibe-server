#!/usr/bin/env bash
# Sets the volume of a lost database aside, so that a new, empty one can take its place (SV-219; scripts/ops/README.md
# section 10, "Recover after the database is lost").
#
#   set-aside-db.sh -f <compose-file> --env-file <env-file>
#
# Stops the containers of the compose project, copies the volume pgdata of the project into a new volume
# <volume>_lost_<UTC time>, compares the two file by file, and removes the original only when they are the same: the next
# `up` then makes an empty one. The copy never goes into a volume that holds something, so a second run cannot write over
# the first copy. When the copy fails (a full disk, an unreadable block) the original is not removed: exit 1, with the
# containers stopped. Exit 2 is a bad command line. It needs free disk space of the size of the volume. The copy holds
# personal data, and nothing removes it but a person.
set -euo pipefail

usage() {
  sed -n '5,5p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}
fail() {
  echo "set-aside-db.sh: $*" >&2
  exit 1
}

compose_file=""
env_file=""
while [ $# -gt 0 ]; do
  case "$1" in
    -f) [ $# -ge 2 ] || usage; compose_file="$2"; shift 2 ;;
    --env-file) [ $# -ge 2 ] || usage; env_file="$2"; shift 2 ;;
    *) usage ;;
  esac
done
[ -n "$compose_file" ] && [ -n "$env_file" ] || usage

dc() { docker compose -f "$compose_file" --env-file "$env_file" "$@"; }
# The output of config holds every value of the env file: only the name of the project leaves the pipe
project="$(dc config | sed -n 's/^name: //p' | tr -d '\r')"
[ -n "$project" ] || fail "cannot read the name of the compose project"
volume="$(docker volume ls -q --filter "label=com.docker.compose.project=$project" \
  --filter "label=com.docker.compose.volume=pgdata" | tr -d '\r')"
[ -n "$volume" ] || fail "the project $project has no database volume; nothing to set aside"
[ "$(wc -l <<< "$volume")" -eq 1 ] || fail "the project $project has more than one database volume"
image="$(dc config --images postgres | tr -d '\r')"
[ -n "$image" ] || fail "the project $project has no image for postgres"
copy="${volume}_lost_$(date -u +%Y%m%dT%H%M%SZ)"

dc down --timeout 60
# MSYS_NO_PATHCONV: Git Bash on Windows would rewrite the two paths inside the container
if ! MSYS_NO_PATHCONV=1 docker run --rm --network none -v "$volume:/from:ro" -v "$copy:/to" --entrypoint sh "$image" -c \
  '[ -n "$(ls -A /from)" ] && [ -z "$(ls -A /to)" ] && cp -a /from/. /to/ && sync -f /to && diff -r /from /to'; then
  echo "set-aside-db.sh: $copy is incomplete; before a new try: docker volume rm $copy" >&2
  fail "the copy failed; $volume is not removed. Do not start PostgreSQL on it"
fi
docker volume rm "$volume" > /dev/null
echo "set $volume aside as $copy"
