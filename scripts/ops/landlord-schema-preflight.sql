-- property-create paper-owner spec 13.3 (SV-353): the counts to read before the migrations of the landlord record run
-- on a database that holds rows, and again after them. Read-only, counts only. Prints check|value|expected (README C3).
-- Usage: psql "service=<name>" -X -f scripts/ops/landlord-schema-preflight.sql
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

SELECT 'properties', count(*)::text, 'STOP from 100000' FROM properties
UNION ALL SELECT 'property_ownerships', count(*)::text, 'STOP from 100000' FROM property_ownerships
UNION ALL SELECT 'inventory_owner_proofs', count(*)::text, 'STOP from 100000' FROM inventory_owner_proofs
UNION ALL SELECT 'inventory_access_logs', count(*)::text, 'STOP from 100000' FROM inventory_access_logs
UNION ALL SELECT 'unvalidated_constraints', count(*)::text, 'STOP unless 0' FROM pg_constraint WHERE NOT convalidated
UNION ALL SELECT 'invalid_indexes', count(*)::text, 'STOP unless 0' FROM pg_index WHERE NOT (indisvalid AND indisready)
-- The OWNER rows valid today have to be exactly one, and of the user the property names (SV-261)
UNION ALL SELECT 'owner_rows_disagree', count(*)::text, 'keep it: the baseline of SV-261'
    FROM properties p
    LEFT JOIN (SELECT property_id, count(*) AS held, min(user_id) AS holder
               FROM property_ownerships
               WHERE relation_type = 'OWNER'
                 AND valid_from <= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                 AND (valid_to IS NULL OR valid_to >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)
               GROUP BY property_id) o ON o.property_id = p.id
    WHERE p.owner_id IS NOT NULL AND (o.held IS DISTINCT FROM 1 OR o.holder IS DISTINCT FROM p.owner_id)
-- The roles are those of RoleName.STAFF
UNION ALL SELECT 'staff_without_phone', count(*)::text, 'keep it: 0 before the paper path is turned on (SV-398)'
    FROM users u
    WHERE u.deleted_at IS NULL AND u.phone_key IS NULL
      AND EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id = ur.role_id
                  WHERE ur.user_id = u.id
                    AND r.name IN ('SALE', 'SALE_LEADER', 'SALES_MANAGER', 'LISTING_REVIEWER', 'ADMIN', 'SUPER_ADMIN',
                                   'EMPLOYEE', 'MANAGER', 'LEADER'));

ROLLBACK;
