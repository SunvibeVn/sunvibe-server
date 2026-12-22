#!/usr/bin/env bash
# Fails when this branch modifies, deletes or renames a versioned Flyway migration (V*.sql, V*.java under
# src/main/java/db/migration, or the logic of one under infrastructure/persistence/migration) that already exists at
# its fork point with <base>: such a migration may have been applied somewhere. Flyway's checksum validation would break for SQL, and for Java nothing else would notice at all. Adding
# migrations, editing the branch's own new ones and repeatable migrations (R__) are fine.
# Fails too when a migration the branch adds has a version that is not later than every migration at the tip of <base>,
# in any module: Flyway runs without out-of-order, so an environment that applied the later one refuses to start (SV-107
# INF-11). The tip, not the fork point: another branch may have merged meanwhile. A pull request checked before that
# merge is not checked again by itself. On main the push run then reports it; staging has no push run, so there the
# branch has to be brought up to date (or its checks run again) before it is merged.
# Usage: scripts/ci/check-migration-history.sh <base-ref-or-sha> [--include-worktree]
#   CI pull request: origin/<base branch> (needs actions/checkout with fetch-depth: 0)
#   CI push: the previous tip (github.event.before); an all-zero sha means a new branch: nothing to compare.
#   --include-worktree also checks uncommitted changes (local use).
# An exception needs the owner's explicit approval in the PR; this check then stays red as the record.
# Tests: node --test "scripts/tests/*.test.mjs"
set -u
base="${1:-}"
mode="${2:-}"
if [ -z "$base" ] || [ -z "${base//0/}" ]; then
  echo "check-migration-history: no base commit (new branch); nothing to compare."
  exit 0
fi
if ! git rev-parse --verify -q "$base^{commit}" >/dev/null; then
  echo "check-migration-history: base '$base' not found. In CI check out with fetch-depth: 0; a push whose previous tip was force-pushed away has no base either." >&2
  exit 1
fi
fork=$(git merge-base "$base" HEAD) || { echo "check-migration-history: no merge base with '$base'." >&2; exit 1; }

pathspec=':(glob)**/src/main/resources/db/migration/**/V*.sql'
java_pathspec=':(glob)**/src/main/java/db/migration/**/V*.java'
# The logic of a Java migration: an edit changes what an environment not yet migrated would do
backfill_pathspec=':(glob)**/src/main/java/**/infrastructure/persistence/migration/**/*.java'
if [ "$mode" = "--include-worktree" ]; then
  changes=$(git diff --name-status --find-renames "$fork" -- "$pathspec" "$java_pathspec" "$backfill_pathspec") || { echo "check-migration-history: git diff failed." >&2; exit 1; }
else
  changes=$(git diff --name-status --find-renames "$fork" HEAD -- "$pathspec" "$java_pathspec" "$backfill_pathspec") || { echo "check-migration-history: git diff failed." >&2; exit 1; }
fi

violations=$(printf '%s\n' "$changes" | awk -F '\t' '$1 ~ /^(M|D|T|R)/ { print "  " $1 "  " $2 }')
if [ -n "$violations" ]; then
  echo "Committed Flyway migrations were changed (status: M modified, D deleted, R renamed, T type changed):" >&2
  printf '%s\n' "$violations" >&2
  echo "Add a new V<yyyyMMddHHmm>__* migration instead (see .claude/rules/flyway.md)." >&2
  exit 1
fi
echo "check-migration-history: no committed migration changed since $(git rev-parse --short "$fork")."

in_folder='(^|/)src/main/(resources|java)/db/migration/([^/]+/)*V[^/]*\.(sql|java)$'
on_base=$(git -c core.quotePath=false ls-tree -r --name-only --full-tree "$base") || { echo "check-migration-history: git ls-tree failed." >&2; exit 1; }
on_base=$(printf '%s\n' "$on_base" | grep -E "$in_folder")   # empty on a base without migrations
if [ "$mode" = "--include-worktree" ]; then
  added=$(git -c core.quotePath=false diff --name-only --no-renames --diff-filter=A "$fork" -- "$pathspec" "$java_pathspec") || { echo "check-migration-history: git diff failed." >&2; exit 1; }
  untracked=$(git -c core.quotePath=false ls-files --full-name --others --exclude-standard -- "$pathspec" "$java_pathspec") || { echo "check-migration-history: git ls-files failed." >&2; exit 1; }
  added=$(printf '%s\n%s\n' "$added" "$untracked")
else
  added=$(git -c core.quotePath=false diff --name-only --no-renames --diff-filter=A "$fork" HEAD -- "$pathspec" "$java_pathspec") || { echo "check-migration-history: git diff failed." >&2; exit 1; }
fi
latest=$(printf '%s\n' "$on_base" | sed -nE 's#^(.*/)?V([0-9]{12})__[^/]*$#\2#p' | sort | tail -n 1)

# Pull request 143 (E05-S9a, stopped) was open when this check came, with two versions that are already too early for
# staging. It is reported, not failed. Rename both files before that work goes on, then delete this list.
known_early=" V202612131000__add_brokerage_agreement_photo_withdrawal_dates.sql V202612131001__create_brokerage_agreement_photo_consent_withdrawals.sql "

unordered=""
early=0
while IFS= read -r path; do
  [ -z "$path" ] && continue
  # Already at the tip of the base (an earlier pull request of this branch was squashed): not new there
  printf '%s\n' "$on_base" | grep -Fxq -- "$path" && continue
  name=${path##*/}
  version=$(printf '%s\n' "$name" | sed -nE 's#^V([0-9]{12})__.*#\1#p')
  if [ -z "$version" ]; then
    unordered="$unordered  $path (its version is not a yyyyMMddHHmm timestamp)"$'\n'
  elif [ -n "$latest" ] && [ "$version" -le "$latest" ]; then
    case "$known_early" in
      *" $name "*) early=1; echo "::warning file=$path::Version $version is not later than $latest, the latest migration of $base: rename it before the merge, or every environment that applied $latest refuses to start." ;;
      *) unordered="$unordered  $path"$'\n' ;;
    esac
  fi
done <<< "$added"
if [ -n "$unordered" ]; then
  echo "New Flyway migrations must be later than the latest one of $base (${latest:-none}):" >&2
  printf '%s' "$unordered" >&2
  echo "Flyway would refuse to start wherever $base is deployed. Rename the file with git mv to a later V<yyyyMMddHHmm>. If it is already committed on another shared branch (main, staging), do not rename it: stop and report it." >&2
  exit 1
fi
[ "$early" = 1 ] || echo "check-migration-history: every new migration is later than ${latest:-none}, the latest one of $base."
exit 0
