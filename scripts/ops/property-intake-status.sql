-- property-create intake spec 4.10, 7.4, 9 (W21, SV-160): the state after V202611061015, before PROPERTY_INTAKE_ENABLED is
-- turned on, once a month while it is on, and before any rollback. Read-only, counts only. Prints check|value|expected (README
-- section C).
-- Usage: psql "service=<name>" -X -f scripts/ops/property-intake-status.sql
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

SELECT 'intake_migrations_missing', (16 - count(*))::text, 'STOP unless 0' FROM flyway_schema_history
    WHERE success AND version BETWEEN '202611061000' AND '202611061015'
UNION ALL SELECT 'unvalidated_constraints', count(*)::text, 'STOP unless 0' FROM pg_constraint
    WHERE conrelid IN ('properties'::regclass, 'units'::regclass) AND NOT convalidated
UNION ALL SELECT 'invalid_indexes', count(*)::text, 'STOP unless 0' FROM pg_index
    WHERE indrelid IN ('properties'::regclass, 'units'::regclass) AND NOT (indisvalid AND indisready)
UNION ALL SELECT 'properties_without_ward_code', count(*)::text, 'STOP above 10000 (spec 4.10)' FROM properties
    WHERE ward_code IS NULL
-- The next number has to lie above every code in use
UNION ALL SELECT 'code_sequence_behind', count(*)::text, 'STOP unless 0' FROM property_intake_code_seq s
    WHERE (SELECT max(substring(property_code FROM '^SV-(?:HOU|BLD|VIL|HMS|CDT|APT)-([0-9]{1,18})$')::bigint)
           FROM properties) >= s.last_value + CASE WHEN s.is_called THEN 1 ELSE 0 END
UNION ALL SELECT 'intakes', count(*)::text, 'above 0: no server older than W21a any more' FROM inventory_intakes
UNION ALL SELECT 'intakes_open', count(*)::text, 'closed to people while the switch is off' FROM inventory_intakes
    WHERE status NOT IN ('ABANDONED', 'COMPLETED')
UNION ALL SELECT 'cases_open', count(*)::text, 'information' FROM inventory_duplicate_cases WHERE status = 'OPEN'
UNION ALL SELECT 'cases_decided', count(*)::text, 'information' FROM inventory_duplicate_cases WHERE status = 'DECIDED';

ROLLBACK;
