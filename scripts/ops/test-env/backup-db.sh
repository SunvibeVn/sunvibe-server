#!/usr/bin/env bash
# Nightly dump of the database (W35a plan Task S3, D-2; SV-219; scripts/ops/README.md "Test environment on one VM").
#
#   backup-db.sh -f <compose-file> --env-file <env-file> [--dir <folder>] [--prefix <name>] [--keep <n>] [--keep-weekly <n>]
#
# Runs pg_dump -Fc in the postgres service through `docker compose exec -T`, as the database container's own user (no
# password on any command line), into <folder>/<prefix>-<UTC time>.dump (default /var/backups/sunvibe-test and
# sunvibe-test), with its SHA-256 beside it in <dump>.sha256. The dump is written under a temporary name and renamed only
# when pg_dump succeeds.
# Retention, over the dumps of this prefix only: the <--keep> newest (default 7), plus the newest dump of each of the
# <--keep-weekly> most recent ISO weeks that have one (default 0); every other dump goes, with its checksum file. A dump
# holds personal data, so the two numbers also say how long deleted data lives on in backups. The dump of this run always
# stays, a name without a real date is left alone, and what a killed run left behind goes after 12 hours.
# A failed dump exits 1 and leaves every earlier dump in place.
set -euo pipefail
umask 077

usage() {
  sed -n '4,4p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}

compose_file=""
env_file=""
dir="/var/backups/sunvibe-test"
prefix="sunvibe-test"
keep=7
keep_weekly=0
while [ $# -gt 0 ]; do
  case "$1" in
    -f) [ $# -ge 2 ] || usage; compose_file="$2"; shift 2 ;;
    --env-file) [ $# -ge 2 ] || usage; env_file="$2"; shift 2 ;;
    --dir) [ $# -ge 2 ] || usage; dir="$2"; shift 2 ;;
    --prefix) [ $# -ge 2 ] || usage; prefix="$2"; shift 2 ;;
    --keep) [ $# -ge 2 ] || usage; keep="$2"; shift 2 ;;
    --keep-weekly) [ $# -ge 2 ] || usage; keep_weekly="$2"; shift 2 ;;
    *) usage ;;
  esac
done
[ -n "$compose_file" ] && [ -n "$env_file" ] || usage
# The prefix goes into file names and a find pattern
[[ "$prefix" =~ ^[a-z][a-z0-9-]{0,40}$ ]] || usage
[[ "$keep" =~ ^[1-9][0-9]{0,2}$ ]] && [[ "$keep_weekly" =~ ^(0|[1-9][0-9]{0,2})$ ]] || usage

mkdir -p "$dir"
name="$prefix-$(date -u +%Y%m%dT%H%M%SZ).dump"
partial="$dir/.$name.partial"
trap 'rm -f "$partial"' EXIT
find "$dir" -maxdepth 1 -type f -name ".$prefix-*.dump.partial" -mmin +720 -delete

# The variables are the container's own, expanded by its shell
# shellcheck disable=SC2016
if ! docker compose -f "$compose_file" --env-file "$env_file" exec -T postgres \
    sh -c 'pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > "$partial" || [ ! -s "$partial" ]; then
  echo "backup-db.sh: dump failed; the earlier dumps in $dir are kept" >&2
  exit 1
fi
sum="$(sha256sum < "$partial" | cut -d' ' -f1)"
# The checksum first: a dump under its final name always has one
printf '%s  %s\n' "$sum" "$name" > "$dir/$name.sha256"
mv -f "$partial" "$dir/$name"
echo "wrote $dir/$name"

# The names sort by time: newest first, so the first dump of a week is the newest of that week
digits="[0-9][0-9][0-9][0-9][0-9][0-9]"
mapfile -t dumps < <(find "$dir" -maxdepth 1 -type f -name "$prefix-${digits}[0-9][0-9]T${digits}Z.dump" -printf '%f\n' | sort -r)
declare -A weeks=()
position=0
for dump in "${dumps[@]}"; do
  day="${dump#"$prefix"-}"
  week="$(date -u -d "${day:0:8}" +%G-%V 2> /dev/null)" || continue
  position=$((position + 1))
  keep_this=0
  if [ "$position" -le "$keep" ] || [ "$dump" = "$name" ]; then keep_this=1; fi
  if [ "${#weeks[@]}" -lt "$keep_weekly" ] && [ -z "${weeks[$week]:-}" ]; then
    weeks[$week]=1
    keep_this=1
  fi
  if [ "$keep_this" = 0 ]; then
    rm -f "$dir/$dump" "$dir/$dump.sha256"
    echo "removed $dir/$dump"
  fi
done
