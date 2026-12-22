#!/usr/bin/env bash
# Is there a recent, undamaged dump? (SV-219; scripts/ops/README.md "Test environment on one VM").
#
#   check-backups.sh --dir <folder> --max-age-hours <n> [--prefix <name>]
#
# Looks at the newest <prefix>-<UTC time>.dump of backup-db.sh (default prefix sunvibe-test): the time in its name is at
# most <n> hours ago, the file is a pg_dump -Fc archive, matches its .sha256 file and is at least half the size of the
# largest dump kept: an emptied database still dumps without an error. While there is little data the schema makes most of
# a dump, and a database that lost its rows can pass. Prints one line and exits 0, or says what is wrong and exits 1 (2 on
# a bad command line). Run it after every backup, from the scheduler that alerts a person: a nightly job that stopped
# running reports nothing by itself. It does not replace a restore (restore-db.sh).
set -euo pipefail

usage() {
  sed -n '4,4p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}
fail() {
  echo "check-backups.sh: $*" >&2
  exit 1
}

dir=""
hours=""
prefix="sunvibe-test"
while [ $# -gt 0 ]; do
  case "$1" in
    --dir) [ $# -ge 2 ] || usage; dir="$2"; shift 2 ;;
    --max-age-hours) [ $# -ge 2 ] || usage; hours="$2"; shift 2 ;;
    --prefix) [ $# -ge 2 ] || usage; prefix="$2"; shift 2 ;;
    *) usage ;;
  esac
done
[ -n "$dir" ] && [[ "$hours" =~ ^[1-9][0-9]{0,3}$ ]] && [[ "$prefix" =~ ^[a-z][a-z0-9-]{0,40}$ ]] || usage
[ -d "$dir" ] || fail "no folder $dir"

# The names sort by time
digits="[0-9][0-9][0-9][0-9][0-9][0-9]"
mapfile -t dumps < <(find "$dir" -maxdepth 1 -type f -name "$prefix-${digits}[0-9][0-9]T${digits}Z.dump" -printf '%f\n' | sort -r)
newest="${dumps[0]:-}"
[ -n "$newest" ] || fail "no dump $prefix-* in $dir"

at="${newest#"$prefix"-}"
taken="$(date -u -d "${at:0:4}-${at:4:2}-${at:6:2} ${at:9:2}:${at:11:2}:${at:13:2}" +%s)" || fail "no time in the name $newest"
age=$(( $(date -u +%s) - taken ))
# A few minutes of clock difference are no fault
[ "$age" -ge -300 ] || fail "$newest is dated in the future; check the clock"
[ "$age" -le $((hours * 3600)) ] || fail "$newest is $((age / 3600)) hours old, more than $hours"

[ "$(LC_ALL=C head -c 5 -- "$dir/$newest")" = "PGDMP" ] || fail "$newest is not a pg_dump -Fc dump file"
[ -f "$dir/$newest.sha256" ] || fail "$newest has no checksum file"
[ "$(cut -d' ' -f1 < "$dir/$newest.sha256")" = "$(sha256sum < "$dir/$newest" | cut -d' ' -f1)" ] \
  || fail "$newest does not match its checksum file"
size="$(wc -c < "$dir/$newest" | tr -d ' ')"
for dump in "${dumps[@]}"; do
  other="$(wc -c < "$dir/$dump" | tr -d ' ')"
  [ $((size * 2)) -ge "$other" ] || fail "$newest is much smaller than $dump: $size bytes against $other"
done
age=$((age > 0 ? age : 0))
echo "ok $newest, $((age / 3600)) hours old, $size bytes"
