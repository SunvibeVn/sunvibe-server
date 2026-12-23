---
name: flyway-migration
description: Create a new Flyway migration safely. Use whenever a database schema or data change is needed.
---
1. git fetch, then find the latest migration across ALL modules and app on both origin/main and origin/staging, not only
   in your checkout (versions are global; flyway.md has the ordering rule):
   for b in origin/main origin/staging; do echo "$b $(git ls-tree -r --name-only --full-tree $b | grep -E 'db/migration/.*V[0-9]{12}__' | sed 's#.*/##' | sort | tail -1)"; done
   Pick the next version with the pattern V<yyyyMMddHHmm>__<snake_case_desc>.sql, using the current time and a value
   later than both.
2. Put the file in the owning module's db/migration folder (the cross-cutting `outbox_events` is owned by `app`,
   ADR-014). Write one concern per file.
   Never edit an existing committed versioned migration (a repeatable R__ file is edited in place).
3. Check backward compatibility with the running app: add columns as nullable or with defaults;
   no drop or rename in the same release that stops using the column.
4. Add indexes for new foreign keys and for columns used in search filters.
5. Run the app or the integration tests against PostgreSQL to apply it, and report the result
   (H2 tests with spring.flyway.enabled=false do NOT prove the migration works). ./gradlew build runs
   FlywayPostgresMigrationTest on Testcontainers (Docker must run).
6. Every migration and every backfill: ask the migration-specialist subagent (hub agent) to review it with its file
   paths, the plan task and the data assumptions (populated tables need the most care); fix Blocker and Major
   findings. It checks the design; this skill lists the steps.
7. Run bash scripts/ci/check-migration-history.sh <base> --include-worktree with the branch the PR goes into
   (origin/main or origin/staging). CI runs it on every PR, but not again when that branch moves: git fetch and run it
   once more right before the merge, and rename a new file that has become too early (git mv, never one that is already
   on main or staging). For a PR into main, other than the promotion of staging, this must print nothing right before
   the merge, because the check does not see it (flyway.md):
   git diff --name-only --no-renames --diff-filter=A origin/main origin/staging -- ':(glob)**/db/migration/**/V*'
8. Ask the owner to read the migration line by line before it leaves the machine: before committing by hand, or, when
   commits are needed earlier (a flow run verifies committed work), before the push, with the migration files listed
   in the report. A populated-data migration stops before the push (G2 D-27).
