-- property-create intake spec 9 (W21, SV-160): what V202611061000 to V202611061015 will meet in a database that already
-- holds properties, before they run. Read-only; ids, codes and ward names of properties and units only; a
-- ward or a unit code is what staff typed, so read the output before it goes into a record. For a database with the units
-- and the place catalog (from V202610161101) that has not finished the intake migrations, a run that failed half-way
-- included: after the last one the codes it looks for are legitimate, and it refuses. A new, empty database needs none of
-- this. Run it once the old servers have stopped (README section C).
-- Prints check|value|expected, then at most 50 rows per hit as hit|id|value; exits non-zero on a hit that stops the deploy.
-- Usage: psql "service=<name>" -X -f scripts/ops/property-intake-preflight.sql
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

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM flyway_schema_history WHERE version = '202611061015' AND success) THEN
        RAISE EXCEPTION 'property-intake-preflight: the intake migrations have run; use property-intake-status.sql';
    END IF;
    IF to_regclass('public.units') IS NULL OR to_regclass('public.wards') IS NULL THEN
        RAISE EXCEPTION 'property-intake-preflight: this history ends before V202610161101; the units or the wards are missing';
    END IF;
END
$$;

-- The three stops. The value lists are those of the code: IntakePropertyCode, PropertyCode, PropertyStatus, PropertyType.
WITH unit_codes AS (
    SELECT property_id, lower(btrim(unit_code) COLLATE "C") AS code_key FROM units GROUP BY 1, 2 HAVING count(*) > 1
)
SELECT 'colliding_unit_codes', count(*)::text, 'STOP unless 0' FROM unit_codes
UNION ALL SELECT 'reserved_property_codes', count(*)::text, 'STOP unless 0' FROM properties
    WHERE property_code ~ '^SV-(HOU|BLD|VIL|HMS|CDT|APT)-'
UNION ALL SELECT 'values_the_code_refuses', count(*)::text, 'STOP unless 0' FROM properties
    WHERE property_code !~ '^[A-Z]{2}-[A-Z]{3}-[0-9]{3,}$'
       OR status NOT IN ('AVAILABLE', 'UNAVAILABLE', 'RENTED', 'SOLD', 'UNDER_MAINTENANCE', 'PENDING_APPROVAL', 'DRAFT')
       OR property_type NOT IN ('STUDIO', 'ONE_BEDROOM', 'TWO_BEDROOM', 'THREE_BEDROOM', 'FOUR_BEDROOM', 'DUPLEX',
                                'PENTHOUSE')
UNION ALL SELECT 'wards_not_in_catalog', count(*)::text, 'read each: the API compares normalized names' FROM properties p
    WHERE NOT EXISTS (SELECT 1 FROM wards w WHERE w.name = p.ward)
UNION ALL SELECT 'ward_names_not_in_catalog', count(DISTINCT p.ward)::text, 'the list below shows 50 at most' FROM properties p
    WHERE NOT EXISTS (SELECT 1 FROM wards w WHERE w.name = p.ward)
UNION ALL SELECT 'properties', count(*)::text, 'STOP above 100000; above 10000 an index comes before the switch' FROM properties
UNION ALL SELECT 'units', count(*)::text, 'STOP above 100000' FROM units
UNION ALL SELECT 'properties_size', pg_size_pretty(pg_total_relation_size('properties')), 'keep it'
UNION ALL SELECT 'units_size', pg_size_pretty(pg_total_relation_size('units')), 'keep it';

(SELECT 'colliding_unit_codes', property_id, lower(btrim(unit_code) COLLATE "C") FROM units
 GROUP BY 2, 3 HAVING count(*) > 1 ORDER BY 2, 3 LIMIT 50)
UNION ALL
(SELECT 'reserved_property_codes', id, property_code FROM properties
 WHERE property_code ~ '^SV-(HOU|BLD|VIL|HMS|CDT|APT)-' ORDER BY id LIMIT 50)
UNION ALL
(SELECT 'values_the_code_refuses', id, format('%s %s %s', property_code, status, property_type) FROM properties
 WHERE property_code !~ '^[A-Z]{2}-[A-Z]{3}-[0-9]{3,}$'
    OR status NOT IN ('AVAILABLE', 'UNAVAILABLE', 'RENTED', 'SOLD', 'UNDER_MAINTENANCE', 'PENDING_APPROVAL', 'DRAFT')
    OR property_type NOT IN ('STUDIO', 'ONE_BEDROOM', 'TWO_BEDROOM', 'THREE_BEDROOM', 'FOUR_BEDROOM', 'DUPLEX', 'PENTHOUSE')
 ORDER BY id LIMIT 50)
UNION ALL
(SELECT 'wards_not_in_catalog', min(p.id), p.ward FROM properties p
 WHERE NOT EXISTS (SELECT 1 FROM wards w WHERE w.name = p.ward) GROUP BY p.ward ORDER BY p.ward LIMIT 50);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM units GROUP BY property_id, lower(btrim(unit_code) COLLATE "C") HAVING count(*) > 1) THEN
        RAISE EXCEPTION 'property-intake-preflight: two unit codes of one property differ only by case or spaces';
    END IF;
    IF EXISTS (SELECT 1 FROM properties
               WHERE property_code ~ '^SV-(HOU|BLD|VIL|HMS|CDT|APT)-'
                  OR property_code !~ '^[A-Z]{2}-[A-Z]{3}-[0-9]{3,}$'
                  OR status NOT IN ('AVAILABLE', 'UNAVAILABLE', 'RENTED', 'SOLD', 'UNDER_MAINTENANCE',
                                    'PENDING_APPROVAL', 'DRAFT')
                  OR property_type NOT IN ('STUDIO', 'ONE_BEDROOM', 'TWO_BEDROOM', 'THREE_BEDROOM', 'FOUR_BEDROOM',
                                           'DUPLEX', 'PENTHOUSE')) THEN
        RAISE EXCEPTION 'property-intake-preflight: a property holds a reserved code or a value the code refuses';
    END IF;
    IF (SELECT count(*) FROM properties) > 100000 OR (SELECT count(*) FROM units) > 100000 THEN
        RAISE EXCEPTION 'property-intake-preflight: too many rows for the index files; take it to the owner';
    END IF;
END
$$;

ROLLBACK;
