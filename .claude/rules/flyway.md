---
paths:
  - "modules/*/src/main/resources/db/migration/**"
  - "modules/*/src/main/java/db/migration/**"
  - "app/src/main/resources/db/migration/**"
---
# Flyway rules
- Folder: modules/<module>/src/main/resources/db/migration/ of the owning module (auth-service, property-service,
  acquisition-service, survey-service, brokerage-service and listing-service have migrations today); the one
  cross-cutting table `outbox_events` lives in app/src/main/resources/db/migration/ (ADR-003 amendment A003-2,
  ADR-014 decision 1); a further table owned by `app` needs a new amendment.
- File name: V<yyyyMMddHHmm>__<snake_case_desc>.sql, e.g. V202610121100__drop_generated_enum_check_constraints.sql.
  Versions are global: the timestamp must be later than every migration of any module and of
  app/src/main/resources/db/migration, at the tip of the branch the PR goes into and not only in your checkout. Flyway
  runs without out-of-order, so an environment that applied a later one refuses to start (SV-107 INF-11).
- main and staging are synced, and each may hold migrations the other lacks: after git fetch, take a version later than
  the latest of both origin/main and origin/staging.
- Apart from the promotion of staging itself, no PR that adds a migration merges into main while origin/staging holds a
  migration that origin/main lacks. Once main has a later version, that promotion can never pass the history check: its
  migrations are then too early, and a file on a shared branch may not be renamed. Promote staging first. The check does
  not see this case; the command in step 7 of the flyway-migration skill lists those migrations (SV-107).
- The other way round: after a migration merges into main, sync main into staging before another migration merges into
  staging.
- A green check is not repeated when the base branch moves. If another migration merged meanwhile, update the branch or
  run the check again before the merge. A new file that is now too early is renamed with git mv, but only while it is
  on no shared branch (main, staging); once it is, stop and report it.
- A backfill that needs a policy only Java has is a Java migration: modules/<module>/src/main/java/db/migration/
  V<yyyyMMddHHmm>__Pascal_or_snake_desc.java, a plain no-arg BaseJavaMigration with a constant getChecksum(), using only
  context.getConnection() (never closed or committed), so it stays in Flyway's transaction. The logic goes in a class the
  test can call, under infrastructure/persistence/migration/ (UserIdentifierKeyBackfill). Flyway keeps no checksum of a
  class: nothing but the history check, which covers that folder too, and the review notices an edit, and a class missing
  from the executable jar is skipped silently, so the rehearsal runs the bootJar (auth-email-access spec 5.3).
- Never edit a committed versioned migration. Fix forward with a new file. The exception is a repeatable
  R__<desc>.sql (master data only, e.g. R__property_master_data.sql): it is edited in place and runs after the versioned
  migrations whenever it changes, so every statement must be safe to repeat (ON CONFLICT ...).
- One concern per migration. Must stay compatible with the currently running app version. Rebuild migrations are
  expand-only; dropping a table or column, a rename or a type narrowing needs explicit owner approval.
- Add an index for every new foreign key. No foreign key across modules: a column that names another module's row is
  a plain id.
- Never drop a column in the same release that stops using it.
- Every table needs a migration. Do not rely on spring.jpa.hibernate.ddl-auto to create tables.
- Proof on PostgreSQL: FlywayPostgresMigrationTest (part of ./gradlew build, needs Docker) applies every migration
  and lets Hibernate validate the mapping. H2 tests with Flyway disabled prove nothing about a migration. That test
  runs on empty tables: it proves neither the run time nor the lock time on populated data (SV-090).
- CI job migration-history (scripts/ci/check-migration-history.sh) fails a PR that modifies, renames or deletes a
  versioned SQL or Java migration that exists on its base branch, or adds one that is not later than the latest there.
  Locally: bash scripts/ci/check-migration-history.sh <base> --include-worktree, with <base> the branch the PR goes into
  (origin/main or origin/staging).

## Locks and populated tables

Use `review-policy.md` for evidence/severity. Steps to create a migration: the flyway-migration skill. PostgreSQL
behavior below is from the version 17 docs (tests run postgres:17.12); recheck it if the server version changes.

- **Mandatory:** Flyway runs each file in one transaction, so every lock is held until the file ends. A migration on
  an existing table starts with `SET LOCAL lock_timeout = '5s'`, so a blocked lock fails the start-up (the runbook
  retries) instead of stalling the queries behind it. Keep a strong lock away from slow work in the same file.
- **Mandatory:** on a populated table, state the cost of each step:
  - `ADD COLUMN` with no default or a non-volatile one changes only metadata. A volatile default rewrites the table
    and its indexes.
  - A column type change rewrites them too, unless the old type is binary coercible to the new one; even then indexes
    may rebuild. Any type change drops the column's statistics (run ANALYZE), and a running old instance can fail with
    `cached plan must not change result type` (not reproduced), so the plan states how old instances are handled;
    stopping them was the owner's decision for the W18 deploy (SV-090), not a default.
  - `SET NOT NULL` scans the table unless a valid CHECK constraint proves that no NULL exists.
  - A new CHECK or FOREIGN KEY on existing rows: `ADD CONSTRAINT ... NOT VALID`, then `VALIDATE CONSTRAINT` in the next
    file (SHARE UPDATE EXCLUSIVE, so reads and writes go on). `ADD FOREIGN KEY` also locks the referenced table.
  - A plain `CREATE INDEX` blocks writes for the whole build: alone in its file with the table's size as the reason
    the build is short (V202611041534__index_survey_checklists_review.sql), or CONCURRENTLY. `IF NOT EXISTS` keeps
    any index of that name without checking that its definition matches.
- **Mandatory:** `CREATE INDEX CONCURRENTLY` (none yet) cannot run in a transaction: own file with a `<file>.sql.conf`
  holding `executeInTransaction=false`, no `IF NOT EXISTS`, `SET lock_timeout` and `RESET` instead of `SET LOCAL`, and a
  `pg_index.indisvalid` check. `spring.flyway.postgresql.transactional-lock: false` is server-wide: record it as such.
  A failed build leaves an INVALID index, so add its recovery to scripts/ops/README.md, which says none can occur today.

References: PostgreSQL 17 [ALTER TABLE](https://www.postgresql.org/docs/17/sql-altertable.html),
[CREATE INDEX](https://www.postgresql.org/docs/17/sql-createindex.html); Flyway
[migrations](https://documentation.red-gate.com/fd/migrations-271585107.html),
[transaction handling](https://documentation.red-gate.com/fd/migration-transaction-handling-273973399.html),
[script configuration](https://documentation.red-gate.com/fd/script-configuration-277578847.html),
[PostgreSQL transactional lock](https://documentation.red-gate.com/fd/flyway-postgresql-transactional-lock-setting-277579114.html).
