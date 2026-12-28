-- property-create paper-owner spec 13.2, 13.3 (SV-353): what the paper path of an owner has left on this database, before
-- any rollback and before the path is turned on. Read-only, counts only. Prints check|value|expected (README C2 to C4).
-- Usage: psql "service=<name>" -X -f scripts/ops/landlord-path-status.sql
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

-- The landlord record that owns a home today (the API's day is Vietnam's): exactly one OWNER row is valid, and it names the
-- record. Two rows of the same record are no owner either, as for the API
WITH landlords AS (
    SELECT o.property_id, min(o.party_id) AS party_id
    FROM property_ownerships o
    WHERE o.relation_type = 'OWNER' AND o.valid_from <= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
      AND (o.valid_to IS NULL OR o.valid_to >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)
    GROUP BY o.property_id
    HAVING count(*) = 1 AND min(o.party_id) IS NOT NULL)
-- The four rollback lines: an older server does not know these rows
SELECT 'landlord_records', count(*)::text, 'before a rollback: 0, else roll forward' FROM landlord_parties
UNION ALL SELECT 'paper_proofs', count(*)::text, 'before a rollback: 0, else roll forward'
    FROM inventory_owner_proofs WHERE party_id IS NOT NULL
UNION ALL SELECT 'properties_without_user_owner', count(*)::text, 'before a rollback: 0, else roll forward'
    FROM properties WHERE owner_id IS NULL
UNION ALL SELECT 'withdrawal_notices_unsent', count(*)::text, 'before a rollback: 0, else roll forward'
    FROM auth_email_notifications WHERE kind = 'OWNER_WITHDRAWAL_RECORDED'
-- An acceptance is cancelled only while no result names it
UNION ALL SELECT 'completed_on_paper_not_accepted', count(*)::text, 'STOP unless 0'
    FROM inventory_intakes i
    JOIN inventory_owner_proofs p ON p.id = i.proof_id
    WHERE i.status = 'COMPLETED' AND p.party_id IS NOT NULL
      AND (p.owner_check <> 'DONE' OR p.cancelled_at IS NOT NULL)
UNION ALL SELECT 'properties_without_a_known_owner', count(*)::text, 'STOP unless 0'
    FROM properties h
    WHERE h.owner_id IS NULL AND NOT EXISTS (SELECT 1 FROM landlords l WHERE l.property_id = h.id)
UNION ALL SELECT 'completed_with_another_owner', count(*)::text, 'STOP unless 0'
    FROM inventory_intakes i
    JOIN inventory_owner_proofs p ON p.id = i.proof_id
    WHERE i.status = 'COMPLETED' AND p.party_id IS NOT NULL
      AND NOT EXISTS (SELECT 1 FROM properties h JOIN landlords l ON l.property_id = h.id
                      WHERE h.id = i.result_property_id AND h.owner_id IS NULL AND l.party_id = p.party_id)
UNION ALL SELECT 'evidence_in_force_on_discarded_record', count(*)::text, 'STOP unless 0'
    FROM inventory_owner_proofs p
    JOIN landlord_parties r ON r.id = p.party_id
    WHERE r.discarded_at IS NOT NULL AND p.withdrawn_at IS NULL AND p.voided_at IS NULL
UNION ALL SELECT 'evidence_with_more_stops_than_its_record', count(*)::text, 'STOP unless 0'
    FROM inventory_owner_proofs p
    JOIN landlord_parties r ON r.id = p.party_id
    WHERE p.party_stops > r.stops
-- The roles are those of RoleName.STAFF
UNION ALL SELECT 'deleted_staff_accounts_with_a_role', count(*)::text, '0, see C4'
    FROM users u
    WHERE u.deleted_at IS NOT NULL
      AND EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id = ur.role_id
                  WHERE ur.user_id = u.id
                    AND r.name IN ('SALE', 'SALE_LEADER', 'SALES_MANAGER', 'LISTING_REVIEWER', 'ADMIN', 'SUPER_ADMIN',
                                   'EMPLOYEE', 'MANAGER', 'LEADER'))
UNION ALL SELECT 'landlord_phone_held_and_pending', count(*)::text, 'STOP unless 0'
    FROM landlord_parties held
    JOIN landlord_parties waiting ON waiting.pending_phone = held.phone AND waiting.id <> held.id
    WHERE held.discarded_at IS NULL AND waiting.discarded_at IS NULL
-- What the server never writes and a constraint may refuse: counted here, because adding it fails on such a row
UNION ALL SELECT 'forgotten_with_a_value', count(*)::text, 'STOP unless 0'
    FROM landlord_parties
    WHERE forgotten_at IS NOT NULL AND num_nonnulls(full_name, phone, pending_name, pending_phone) > 0
UNION ALL SELECT 'corrected_not_voided', count(*)::text, 'STOP unless 0'
    FROM inventory_owner_proofs WHERE corrected_at IS NOT NULL AND voided_at IS NULL
UNION ALL SELECT 'typed_value_alone', count(*)::text, 'STOP unless 0'
    FROM inventory_owner_proofs WHERE num_nonnulls(name_on_document, typed_phone) = 1;

ROLLBACK;
