-- After a start that ran migrations, before traffic (scripts/ops/README.md section A). Read-only; counts and names of
-- schema objects only, never a row. Prints check|value|expected and exits non-zero when a STOP check fails. The rows that
-- say "first start: 0" are 0 only on a new database; read them, they stop nothing.
-- Usage: psql "service=<name>" -X -f scripts/ops/first-start-check.sql
\set QUIET on
\set ON_ERROR_STOP on
\pset format unaligned
\pset tuples_only on
\pset fieldsep '|'

BEGIN TRANSACTION READ ONLY;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '60s';
-- A parallel plan prints the lines in another order on a large table
SET LOCAL max_parallel_workers_per_gather = 0;

SELECT 'migrations_failed', count(*)::text, 'STOP unless 0' FROM flyway_schema_history WHERE NOT success
UNION ALL SELECT 'migrations_applied', count(*)::text, 'the number of the release' FROM flyway_schema_history
    WHERE success AND version IS NOT NULL
UNION ALL SELECT 'last_migration', max(version), 'the last file of the release' FROM flyway_schema_history WHERE success
UNION ALL SELECT 'migrations_total_ms', sum(execution_time)::text, 'keep it' FROM flyway_schema_history
UNION ALL SELECT 'unvalidated_constraints', count(*)::text, 'STOP unless 0' FROM pg_constraint c
    JOIN pg_namespace n ON n.oid = c.connamespace WHERE n.nspname = 'public' AND NOT c.convalidated
UNION ALL SELECT 'invalid_indexes', count(*)::text, 'STOP unless 0' FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid
    JOIN pg_namespace n ON n.oid = c.relnamespace WHERE n.nspname = 'public' AND NOT (i.indisvalid AND i.indisready)
UNION ALL SELECT 'triggers_not_enabled', count(*)::text, 'STOP unless 0' FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public' AND NOT t.tgisinternal AND t.tgenabled <> 'O'
UNION ALL SELECT 'sign_in_loss_trigger', count(*)::text, 'STOP unless 1' FROM pg_trigger
    WHERE tgname = 'trg_users_count_sign_in_loss' AND tgrelid = 'users'::regclass
UNION ALL SELECT 'provinces', count(*)::text, 'STOP when 0' FROM provinces
UNION ALL SELECT 'wards', count(*)::text, 'STOP when 0' FROM wards
UNION ALL SELECT 'roles', count(*)::text, 'STOP when 0' FROM roles
UNION ALL SELECT 'accounts', count(*)::text, 'first start: 0' FROM users
UNION ALL SELECT 'owner_leads', count(*)::text, 'first start: 0' FROM owner_leads
UNION ALL SELECT 'properties', count(*)::text, 'first start: 0' FROM properties
UNION ALL SELECT 'survey_checklists', count(*)::text, 'first start: 0' FROM survey_checklists
UNION ALL SELECT 'listings', count(*)::text, 'first start: 0' FROM listings;

-- The slowest files, the measurement of SV-090: script|milliseconds
SELECT script, execution_time FROM flyway_schema_history WHERE success ORDER BY execution_time DESC, version LIMIT 5;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM flyway_schema_history WHERE NOT success) THEN
        RAISE EXCEPTION 'first-start-check: a migration is recorded as failed';
    END IF;
    IF EXISTS (SELECT 1 FROM pg_constraint c JOIN pg_namespace n ON n.oid = c.connamespace
               WHERE n.nspname = 'public' AND NOT c.convalidated) THEN
        RAISE EXCEPTION 'first-start-check: a constraint is not validated';
    END IF;
    IF EXISTS (SELECT 1 FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid
               JOIN pg_namespace n ON n.oid = c.relnamespace
               WHERE n.nspname = 'public' AND NOT (i.indisvalid AND i.indisready)) THEN
        RAISE EXCEPTION 'first-start-check: an index is not valid';
    END IF;
    IF EXISTS (SELECT 1 FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid
               JOIN pg_namespace n ON n.oid = c.relnamespace
               WHERE n.nspname = 'public' AND NOT t.tgisinternal AND t.tgenabled <> 'O')
       OR NOT EXISTS (SELECT 1 FROM pg_trigger
                      WHERE tgname = 'trg_users_count_sign_in_loss' AND tgrelid = 'users'::regclass) THEN
        RAISE EXCEPTION 'first-start-check: a trigger is missing or not enabled';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM provinces) OR NOT EXISTS (SELECT 1 FROM wards) OR NOT EXISTS (SELECT 1 FROM roles) THEN
        RAISE EXCEPTION 'first-start-check: the place catalog or the roles are empty';
    END IF;
END
$$;

ROLLBACK;
